package com.enterprise.legacy.pipeline.parsing;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JavaSourceParsingService {
    private static final String CHECKPOINT_SUFFIX = ".java-parse-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".java-facts.jsonl";

    public JavaSourceParsingService() {
        ParserConfiguration configuration = new ParserConfiguration();
        configuration.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_7);
        StaticJavaParser.setConfiguration(configuration);
    }

    public JavaParsingSummary parse(Path sourceRoot, Path outputDirectory) throws IOException {
        Path normalizedRoot = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalizedRoot)) {
            throw new IllegalArgumentException("Source root is not a directory: " + normalizedRoot);
        }
        Files.createDirectories(outputDirectory);

        String rootName = normalizedRoot.getFileName().toString();
        Path checkpoint = outputDirectory.resolve(rootName + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(rootName + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();

        long parsed = 0;
        long failed = 0;
        long unchanged = 0;
        long types = 0;
        long methods = 0;
        long reflections = 0;

        try (var walk = Files.walk(normalizedRoot);
             BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                     StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            var sources = walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase().endsWith(".java"))
                    .filter(path -> !isExcluded(normalizedRoot, path))
                    .filter(path -> !path.toAbsolutePath().normalize().startsWith(outputDirectory.toAbsolutePath().normalize()));

            for (Path path : (Iterable<Path>) sources::iterator) {
                String relative = normalizedRoot.relativize(path).toString().replace('\\', '/');
                String sha256 = hashFile(path);
                if (sha256.equals(prior.get(relative))) {
                    unchanged++;
                    current.put(relative, sha256);
                    continue;
                }

                JavaParseResult result = parseOne(normalizedRoot, path, sha256);
                writer.write(toJson(result));
                writer.newLine();
                current.put(relative, sha256);
                writeCheckpoint(checkpoint, current);

                types += result.types().size();
                methods += result.methods().size();
                reflections += result.reflections().size();
                if (result.parsed()) {
                    parsed++;
                } else {
                    failed++;
                }
            }
        }

        writeCheckpoint(checkpoint, current);
        return new JavaParsingSummary(parsed, failed, unchanged, types, methods, reflections);
    }

    public JavaParseResult parseOne(Path sourceRoot, Path path, String sha256) throws IOException {
        String relative = sourceRoot.relativize(path).toString().replace('\\', '/');
        try {
            CompilationUnit unit = StaticJavaParser.parse(path);
            String packageName = unit.getPackageDeclaration()
                    .map(declaration -> declaration.getNameAsString()).orElse("");
            List<String> imports = unit.getImports().stream()
                    .map(importDeclaration -> importDeclaration.getNameAsString()).toList();

            List<JavaTypeFact> typeFacts = new ArrayList<>();
            List<JavaMethodFact> methodFacts = new ArrayList<>();
            List<ReflectionFact> reflectionFacts = new ArrayList<>();

            unit.findAll(ClassOrInterfaceDeclaration.class).forEach(type -> {
                String name = type.getFullyQualifiedName().orElse(type.getNameAsString());
                typeFacts.add(new JavaTypeFact(
                        name,
                        type.isInterface() ? "INTERFACE" : "CLASS",
                        type.getBegin().map(position -> position.line).orElse(0),
                        annotations(type.getAnnotations()),
                        type.getExtendedTypes().stream().map(Object::toString).toList(),
                        type.getImplementedTypes().stream().map(Object::toString).toList()));
            });

            unit.findAll(EnumDeclaration.class).forEach(type ->
                    typeFacts.add(new JavaTypeFact(
                            type.getFullyQualifiedName().orElse(type.getNameAsString()),
                            "ENUM",
                            type.getBegin().map(position -> position.line).orElse(0),
                            annotations(type.getAnnotations()),
                            List.of(),
                            type.getImplementedTypes().stream().map(Object::toString).toList())));

            unit.findAll(AnnotationDeclaration.class).forEach(type ->
                    typeFacts.add(new JavaTypeFact(
                            type.getFullyQualifiedName().orElse(type.getNameAsString()),
                            "ANNOTATION",
                            type.getBegin().map(position -> position.line).orElse(0),
                            annotations(type.getAnnotations()),
                            List.of(),
                            List.of())));

            unit.findAll(MethodDeclaration.class).forEach(method ->
                    methodFacts.add(methodFact(method, declaringType(method))));

            for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
                String methodName = call.getNameAsString();
                if ("forName".equals(methodName) || "invoke".equals(methodName)
                        || "getDeclaredMethod".equals(methodName)
                        || "getMethod".equals(methodName)
                        || "newInstance".equals(methodName)) {
                    if (call.toString().contains("Class.") || "invoke".equals(methodName)
                            || "forName".equals(methodName) || "getMethod".equals(methodName)
                            || "getDeclaredMethod".equals(methodName) || "newInstance".equals(methodName)) {
                        reflectionFacts.add(new ReflectionFact(
                                containingType(call),
                                methodName,
                                call.toString(),
                                call.getBegin().map(position -> position.line).orElse(0),
                                reflectionKind(methodName)));
                    }
                }
            }
            return new JavaParseResult(relative, sha256, packageName, imports,
                    typeFacts, methodFacts, reflectionFacts, List.of(), true);
        } catch (Exception exception) {
            return new JavaParseResult(relative, sha256, "",
                    List.of(), List.of(), List.of(), List.of(),
                    List.of(exception.getClass().getSimpleName() + ": " + exception.getMessage()), false);
        }
    }

    private JavaMethodFact methodFact(MethodDeclaration method, String declaringType) {
        long complexity = 1;
        complexity += method.findAll(com.github.javaparser.ast.stmt.IfStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.ForStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.ForEachStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.WhileStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.DoStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.SwitchEntry.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.CatchClause.class).size();
        complexity += method.findAll(com.github.javaparser.ast.expr.ConditionalExpr.class).size();

        List<String> parameters = method.getParameters().stream()
                .map(parameter -> parameter.getTypeAsString()).toList();
        return new JavaMethodFact(
                declaringType,
                method.getNameAsString(),
                method.getTypeAsString(),
                method.getDeclarationAsString(false, false, true),
                method.getBegin().map(position -> position.line).orElse(0),
                annotations(method.getAnnotations()),
                parameters,
                complexity);
    }

    private static String declaringType(MethodDeclaration method) {
        return method.findAncestor(ClassOrInterfaceDeclaration.class)
                .flatMap(type -> type.getFullyQualifiedName())
                .orElseGet(() -> method.findAncestor(ClassOrInterfaceDeclaration.class)
                        .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));
    }

    private static String containingType(MethodCallExpr call) {
        return call.findAncestor(ClassOrInterfaceDeclaration.class)
                .flatMap(type -> type.getFullyQualifiedName())
                .orElseGet(() -> call.findAncestor(ClassOrInterfaceDeclaration.class)
                        .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));
    }

    private static List<String> annotations(List<AnnotationExpr> annotations) {
        return annotations.stream().map(AnnotationExpr::getNameAsString).toList();
    }

    private static String reflectionKind(String methodName) {
        return switch (methodName) {
            case "forName" -> "CLASS_FOR_NAME";
            case "invoke" -> "METHOD_INVOKE";
            case "getDeclaredMethod", "getMethod" -> "METHOD_LOOKUP";
            case "newInstance" -> "CONSTRUCTOR_INSTANTIATION";
            default -> "UNKNOWN";
        };
    }

    private boolean isExcluded(Path root, Path path) {
        Path relative = root.relativize(path);
        for (Path segment : relative) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> readCheckpoint(Path checkpoint) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(checkpoint)) {
            return values;
        }
        try (BufferedReader reader = Files.newBufferedReader(checkpoint, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int separator = line.indexOf('\t');
                if (separator > 0) {
                    values.put(line.substring(0, separator), line.substring(separator + 1));
                }
            }
        }
        return values;
    }

    private void writeCheckpoint(Path checkpoint, Map<String, String> current) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(checkpoint, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (var entry : current.entrySet()) {
                writer.write(entry.getKey());
                writer.write('\t');
                writer.write(entry.getValue());
                writer.newLine();
            }
        }
    }

    private String hashFile(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream input = new DigestInputStream(
                    Files.newInputStream(path), digest)) {
                byte[] buffer = new byte[1024 * 1024];
                while (input.read(buffer) != -1) {
                    // Stream in bounded 1 MB chunks.
                }
            }
            byte[] bytes = digest.digest();
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                result.append(Character.forDigit((value >>> 4) & 0xf, 16));
                result.append(Character.forDigit(value & 0xf, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String toJson(JavaParseResult result) {
        StringBuilder json = new StringBuilder();
        json.append("{\"relativePath\":\"").append(escape(result.relativePath()))
                .append("\",\"sha256\":\"").append(result.sha256())
                .append("\",\"packageName\":\"").append(escape(result.packageName()))
                .append("\",\"parsed\":").append(result.parsed())
                .append(",\"imports\":").append(toStringArray(result.imports()))
                .append(",\"types\":").append(toTypeArray(result.types()))
                .append(",\"methods\":").append(toMethodArray(result.methods()))
                .append(",\"reflections\":").append(toReflectionArray(result.reflections()))
                .append(",\"parseProblems\":").append(toStringArray(result.parseProblems()))
                .append('}');
        return json.toString();
    }

    private static String toTypeArray(List<JavaTypeFact> types) {
        List<String> values = types.stream().map(type ->
                "{\"name\":\"" + escape(type.name())
                        + "\",\"kind\":\"" + escape(type.kind())
                        + "\",\"line\":" + type.line()
                        + ",\"annotations\":" + toStringArray(type.annotations())
                        + ",\"extendedTypes\":" + toStringArray(type.extendedTypes())
                        + ",\"implementedTypes\":" + toStringArray(type.implementedTypes())
                        + '}').toList();
        return "[" + String.join(",", values) + "]";
    }

    private static String toMethodArray(List<JavaMethodFact> methods) {
        List<String> values = methods.stream().map(method ->
                "{\"declaringType\":\"" + escape(method.declaringType())
                        + "\",\"name\":\"" + escape(method.name())
                        + "\",\"returnType\":\"" + escape(method.returnType())
                        + "\",\"signature\":\"" + escape(method.signature())
                        + "\",\"line\":" + method.line()
                        + ",\"annotations\":" + toStringArray(method.annotations())
                        + ",\"parameterTypes\":" + toStringArray(method.parameterTypes())
                        + ",\"cyclomaticComplexity\":" + method.cyclomaticComplexity()
                        + '}').toList();
        return "[" + String.join(",", values) + "]";
    }

    private static String toReflectionArray(List<ReflectionFact> reflections) {
        List<String> values = reflections.stream().map(reflection ->
                "{\"declaringType\":\"" + escape(reflection.declaringType())
                        + "\",\"method\":\"" + escape(reflection.method())
                        + "\",\"expression\":\"" + escape(reflection.expression())
                        + "\",\"line\":" + reflection.line()
                        + ",\"kind\":\"" + escape(reflection.kind())
                        + "\"}").toList();
        return "[" + String.join(",", values) + "]";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream().map(JavaSourceParsingService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\t' -> escaped.append("\\t");
                case '\r' -> escaped.append("\\r");
                case '\n' -> escaped.append("\\n");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }
}

package com.enterprise.discovery.parser.java;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.enterprise.discovery.parser.java.model.JavaAstArtifact;
import com.enterprise.discovery.parser.java.model.JavaFieldArtifact;
import com.enterprise.discovery.parser.java.model.JavaMethodArtifact;
import com.enterprise.discovery.parser.java.model.ReflectionCallArtifact;
import com.enterprise.discovery.parser.java.model.JavaTypeArtifact;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Java6AstParser {
    private static final int BATCH_SIZE = 500;
    private final ObjectMapper objectMapper;

    public Java6AstParser(ObjectMapper objectMapper) {
        ParserConfiguration configuration = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_7);
        StaticJavaParser.setConfiguration(configuration);
        this.objectMapper = objectMapper;
    }

    public JavaParsingSummary parseBatch(List<Path> sources, Path sourceRoot,
                                         Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long parsed = 0;
        long failed = 0;
        long methods = 0;
        long semanticMethods = 0;
        long reflections = 0;

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sources.size());
                List<Path> batch = new ArrayList<>(sources.subList(start, end));
                for (Path source : batch) {
                    JavaAstArtifact artifact = parseOne(sourceRoot, source);
                    writer.write(objectMapper.writeValueAsString(artifact));
                    writer.write('\n');
                    if (artifact.parsed()) parsed++;
                    else failed++;
                    methods += artifact.methods().size();
                    semanticMethods += artifact.methods().stream()
                            .filter(JavaMethodArtifact::requiresSemanticAnalysis).count();
                    reflections += artifact.reflectionCalls().size();
                }
                batch.clear();
                System.gc();
            }
        }
        return new JavaParsingSummary(parsed, failed, methods, semanticMethods, reflections);
    }

    public JavaAstArtifact parseOne(Path sourceRoot, Path source) throws IOException {
        String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
        String sha256 = Sha256.hash(source);
        try {
            CompilationUnit unit = StaticJavaParser.parse(source);
            String packageName = unit.getPackageDeclaration()
                    .map(declaration -> declaration.getNameAsString()).orElse("");
            List<String> imports = unit.getImports().stream()
                    .map(importDeclaration -> importDeclaration.getNameAsString()).toList();

            List<JavaTypeArtifact> types = new ArrayList<>();
            unit.findAll(ClassOrInterfaceDeclaration.class).forEach(type ->
                    types.add(typeArtifact(type)));
            unit.findAll(EnumDeclaration.class).forEach(type ->
                    types.add(new JavaTypeArtifact(
                            type.getFullyQualifiedName().orElse(type.getNameAsString()),
                            "ENUM",
                            type.getModifiers().stream().map(Object::toString).toList(),
                            type.getAnnotations().stream().map(Object::toString).toList(),
                            "",
                            type.getImplementedTypes().stream().map(Object::toString).toList(),
                            type.getBegin().map(position -> position.line).orElse(0),
                            type.getEnd().map(position -> position.line).orElse(0),
                            type.findAncestor(ClassOrInterfaceDeclaration.class).isPresent())));
            unit.findAll(AnnotationDeclaration.class).forEach(type ->
                    types.add(new JavaTypeArtifact(
                            type.getFullyQualifiedName().orElse(type.getNameAsString()),
                            "ANNOTATION",
                            type.getModifiers().stream().map(Object::toString).toList(),
                            type.getAnnotations().stream().map(Object::toString).toList(),
                            "", List.of(),
                            type.getBegin().map(position -> position.line).orElse(0),
                            type.getEnd().map(position -> position.line).orElse(0),
                            type.findAncestor(ClassOrInterfaceDeclaration.class).isPresent())));

            List<JavaFieldArtifact> fields = new ArrayList<>();
            unit.findAll(FieldDeclaration.class).forEach(field ->
                    field.getVariables().forEach(variable ->
                            fields.add(new JavaFieldArtifact(
                                    declaringType(field),
                                    variable.getNameAsString(),
                                    variable.getTypeAsString(),
                                    field.getModifiers().stream().map(Object::toString).toList(),
                                    field.getAnnotations().stream().map(Object::toString).toList(),
                                    field.getBegin().map(position -> position.line).orElse(0)))));

            List<JavaMethodArtifact> methods = new ArrayList<>();
            unit.findAll(MethodDeclaration.class).forEach(method ->
                    methods.add(methodArtifact(method)));

            List<ReflectionCallArtifact> reflections = new ArrayList<>();
            unit.findAll(MethodCallExpr.class).forEach(call -> {
                ReflectionCallArtifact artifact = reflectionArtifact(call);
                if (artifact != null) reflections.add(artifact);
            });

            return new JavaAstArtifact(relative, sha256, packageName, imports,
                    types, methods, fields, reflections, true, null);
        } catch (Exception exception) {
            return new JavaAstArtifact(relative, sha256, "", List.of(), List.of(),
                    List.of(), List.of(), List.of(), false,
                    exception.getClass().getSimpleName() + ": " + exception.getMessage());
        }
    }

    private JavaTypeArtifact typeArtifact(ClassOrInterfaceDeclaration type) {
        boolean nested = type.findAncestor(ClassOrInterfaceDeclaration.class).isPresent();
        String name = type.getNameAsString();
        if (nested) {
            name = type.findAncestor(ClassOrInterfaceDeclaration.class)
                    .map(parent -> parent.getNameAsString() + "." + type.getNameAsString())
                    .orElse(name);
        } else {
            name = type.getFullyQualifiedName().orElse(name);
        }
        return new JavaTypeArtifact(
                name,
                type.isInterface() ? "INTERFACE" : "CLASS",
                type.getModifiers().stream().map(Object::toString).toList(),
                type.getAnnotations().stream().map(Object::toString).toList(),
                type.getExtendedTypes().stream().findFirst().map(Object::toString).orElse(""),
                type.getImplementedTypes().stream().map(Object::toString).toList(),
                type.getBegin().map(position -> position.line).orElse(0),
                type.getEnd().map(position -> position.line).orElse(0),
                nested);
    }

    private JavaMethodArtifact methodArtifact(MethodDeclaration method) {
        long complexity = mccabe(method);
        TriageResult triage = triage(method, complexity);
        String declaringType = declaringType(method);
        return new JavaMethodArtifact(
                declaringType,
                method.getNameAsString(),
                method.getDeclarationAsString(false, false, true),
                method.getTypeAsString(),
                method.getModifiers().stream().map(Object::toString).toList(),
                method.getAnnotations().stream().map(Object::toString).toList(),
                method.getParameters().stream().map(parameter -> parameter.getTypeAsString()).toList(),
                method.getThrownExceptions().stream().map(Object::toString).toList(),
                method.getBegin().map(position -> position.line).orElse(0),
                method.getEnd().map(position -> position.line).orElse(0),
                complexity,
                triage.requires(),
                triage.reason());
    }

    private ReflectionCallArtifact reflectionArtifact(MethodCallExpr call) {
        String name = call.getNameAsString();
        String kind = switch (name) {
            case "forName" -> "CLASS_FOR_NAME";
            case "invoke" -> "METHOD_INVOKE";
            case "newInstance" -> "CONSTRUCTOR_NEW_INSTANCE";
            default -> null;
        };
        if (kind == null) return null;
        String literal = "";
        if (!call.getArguments().isEmpty()
                && call.getArgument(0).isStringLiteralExpr()) {
            literal = call.getArgument(0).asStringLiteralExpr().getValue();
        }
        return new ReflectionCallArtifact(
                call.findAncestor(ClassOrInterfaceDeclaration.class)
                        .flatMap(type -> type.getFullyQualifiedName())
                        .orElse(call.findAncestor(ClassOrInterfaceDeclaration.class)
                                .map(ClassOrInterfaceDeclaration::getNameAsString).orElse("")),
                name,
                call.getBegin().map(position -> position.line).orElse(0),
                call.toString(),
                literal,
                kind);
    }

    private TriageResult triage(MethodDeclaration method, long complexity) {
        String name = method.getNameAsString().toLowerCase(Locale.ROOT);
        if (method.isAbstract() || method.isNative()) {
            return new TriageResult(false, "DECLARATION_ONLY");
        }
        if (name.startsWith("get") && method.getParameters().isEmpty()
                && method.getBody().isPresent()
                && method.getBody().get().getStatements().size() <= 1) {
            return new TriageResult(false, "GETTER");
        }
        if (name.startsWith("set") && method.getParameters().size() == 1
                && method.getBody().isPresent()
                && method.getBody().get().getStatements().size() <= 1) {
            return new TriageResult(false, "SETTER");
        }
        if (name.equals("tostring") || name.equals("equals") || name.equals("hashcode")) {
            return new TriageResult(false, "STANDARD_OBJECT_METHOD");
        }
        if (method.getNameAsString().equals(method.findAncestor(ClassOrInterfaceDeclaration.class)
                .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""))) {
            return new TriageResult(false, "CONSTRUCTOR");
        }
        String source = method.toString();
        if (source.matches("(?is).*\\b(forName|invoke|newInstance)\\s*\\(.*")) {
            return new TriageResult(true, "REFLECTION_CALL");
        }
        if (source.matches("(?is).*\\b(Statement|PreparedStatement|CallableStatement|executeQuery|executeUpdate|EJB|JNDI|lookup)\\b.*")) {
            return new TriageResult(true, "DATABASE_OR_ENTERPRISE_ACCESS");
        }
        if (complexity > 2) {
            return new TriageResult(true, "MCCABE_COMPLEXITY_GT_2");
        }
        return new TriageResult(false, "NO_BUSINESS_LOGIC_SIGNAL");
    }

    private long mccabe(MethodDeclaration method) {
        long complexity = 1;
        complexity += method.findAll(com.github.javaparser.ast.stmt.IfStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.ForStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.ForEachStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.WhileStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.DoStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.SwitchEntry.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.CatchClause.class).size();
        complexity += method.findAll(com.github.javaparser.ast.expr.ConditionalExpr.class).size();
        return complexity;
    }

    private static String declaringType(com.github.javaparser.ast.Node node) {
        if (node.findAncestor(ClassOrInterfaceDeclaration.class).isPresent()) {
            ClassOrInterfaceDeclaration type = node.findAncestor(ClassOrInterfaceDeclaration.class).get();
            return type.getFullyQualifiedName().orElse(type.getNameAsString());
        }
        return "";
    }

    private record TriageResult(boolean requires, String reason) {
    }
}

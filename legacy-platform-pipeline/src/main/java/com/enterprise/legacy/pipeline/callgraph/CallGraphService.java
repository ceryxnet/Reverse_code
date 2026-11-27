package com.enterprise.legacy.pipeline.callgraph;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class CallGraphService {
    private static final String CHECKPOINT_SUFFIX = ".callgraph-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".callgraph.jsonl";

    public CallGraphSummary discover(Path sourceRoot, Path outputDirectory) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Source root is not a directory: " + root);
        }
        Files.createDirectories(outputDirectory);
        Path checkpoint = outputDirectory.resolve(root.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(root.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();
        Map<String, List<String>> existingFacts = readExistingFacts(jsonl);
        Map<String, String> methodFiles = new LinkedHashMap<>();
        Set<String> knownMethods = new LinkedHashSet<>();
        List<CallEdgeFact> edges = new ArrayList<>();
        List<String> jsonLines = new ArrayList<>();
        Totals totals = new Totals();

        try (var walk = Files.walk(root)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> isJava(path) || isClass(path) || isArchive(path))
                    .filter(path -> !path.toAbsolutePath().normalize()
                            .startsWith(outputDirectory.toAbsolutePath().normalize()));

            for (Path path : (Iterable<Path>) files::iterator) {
                String relative = relative(root, path);
                String sha256 = hashFile(path);
                if (sha256.equals(prior.get(relative))) {
                    totals.unchanged++;
                    current.put(relative, sha256);
                    List<String> preserved = existingFacts.getOrDefault(relative, List.of());
                    for (String fact : preserved) {
                        if (fact.contains("\"resolution\":\"RESOLVED\"")) totals.resolvedEdges++;
                        if (fact.contains("\"resolution\":\"UNRESOLVED\"")) totals.unresolvedEdges++;
                    }
                    totals.methods += countPreservedMethods(preserved);
                    jsonLines.addAll(preserved);
                    continue;
                }

                try {
                    if (isJava(path)) {
                        totals.javaFiles++;
                        JavaFacts facts = parseJava(path, relative);
                        knownMethods.addAll(facts.methods());
                        for (var entry : facts.methodFiles().entrySet()) {
                            methodFiles.putIfAbsent(entry.getKey(), entry.getValue());
                        }
                        edges.addAll(facts.edges());
                        totals.methods += facts.methods().size();
                    } else if (isClass(path)) {
                        totals.classFiles++;
                        BytecodeFacts facts = parseClass(Files.newInputStream(path),
                                relative, null);
                        knownMethods.addAll(facts.methods());
                        edges.addAll(facts.edges());
                        totals.methods += facts.methods().size();
                    } else {
                        totals.jarFiles++;
                        BytecodeFacts facts = parseJar(path);
                        knownMethods.addAll(facts.methods());
                        edges.addAll(facts.edges());
                        totals.methods += facts.methods().size();
                    }
                } catch (Exception exception) {
                    totals.parseFailures++;
                }
                current.put(relative, sha256);
                writeCheckpoint(checkpoint, current);
            }
        }

        Set<String> resolved = new LinkedHashSet<>();
        List<CallEdgeFact> resolvedEdges = new ArrayList<>();
        for (CallEdgeFact edge : edges) {
            String resolution = edge.callee();
            boolean isResolved = knownMethods.contains(resolution)
                    || knownMethods.stream().anyMatch(method ->
                    method.endsWith("." + simpleMethodName(resolution)));
            if (isResolved) {
                resolvedEdges.add(new CallEdgeFact(edge.caller(), edge.callee(),
                        edge.line(), edge.sourceFile(), "RESOLVED", edge.archiveName()));
                resolved.add(edge.callee());
                totals.resolvedEdges++;
            } else {
                resolvedEdges.add(new CallEdgeFact(edge.caller(), edge.callee(),
                        edge.line(), edge.sourceFile(), "UNRESOLVED", edge.archiveName()));
                totals.unresolvedEdges++;
            }
        }

        totals.cyclicComponents = countCyclicComponents(resolvedEdges);
        totals.deadCodeCandidates = countDeadCodeCandidates(resolvedEdges, knownMethods);

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : jsonLines) {
                writer.write(line);
                writer.newLine();
            }
            for (CallEdgeFact edge : resolvedEdges) {
                writer.write("{\"kind\":\"CALL_EDGE\"," + toJson(edge) + "}");
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, current);
        return new CallGraphSummary(totals.javaFiles, totals.classFiles, totals.jarFiles,
                totals.methods, totals.resolvedEdges, totals.unresolvedEdges,
                totals.cyclicComponents, totals.deadCodeCandidates,
                totals.unchanged, totals.parseFailures);
    }

    private JavaFacts parseJava(Path path, String relative) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(path);
        List<String> methods = new ArrayList<>();
        Map<String, String> methodFiles = new LinkedHashMap<>();
        List<CallEdgeFact> edges = new ArrayList<>();

        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            String typeName = type.getFullyQualifiedName().orElse(type.getNameAsString());
            for (MethodDeclaration method : type.getMethods()) {
                String qualifiedMethod = typeName + "." + method.getNameAsString();
                methods.add(qualifiedMethod);
                methodFiles.put(qualifiedMethod, relative);
                for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                    String calleeName = call.getScope()
                            .map(scope -> scope.toString())
                            .orElse(typeName);
                    String calleeMethod = calleeName + "." + call.getNameAsString();
                    edges.add(new CallEdgeFact(qualifiedMethod, calleeMethod,
                            call.getBegin().map(position -> position.line).orElse(0),
                            relative, "PENDING", ""));
                }
            }
        }
        return new JavaFacts(methods, methodFiles, edges);
    }

    private BytecodeFacts parseClass(InputStream input, String sourceFile, String archiveName)
            throws IOException {
        List<String> methods = new ArrayList<>();
        List<CallEdgeFact> edges = new ArrayList<>();
        new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                private String owner;

                @Override
                public void visit(int version, int access, String name, String signature,
                                  String superName, String[] interfaces) {
                    owner = name.replace('/', '.');
                }

                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    if ((access & Opcodes.ACC_SYNTHETIC) != 0) return null;
                    String caller = owner + "." + name;
                    methods.add(caller);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String calledOwner,
                                                    String calledName, String calledDescriptor,
                                                    boolean isInterface) {
                            String callee = calledOwner.replace('/', '.') + "." + calledName;
                            edges.add(new CallEdgeFact(caller, callee, 0,
                                    sourceFile, "PENDING", archiveName == null ? "" : archiveName));
                        }
                    };
                }
            }, 0);
        return new BytecodeFacts(methods, edges);
    }

    private BytecodeFacts parseJar(Path path) throws IOException {
        List<String> methods = new ArrayList<>();
        List<CallEdgeFact> edges = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(path))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.getName().endsWith(".class")) continue;
                BytecodeFacts facts = parseClass(zip, entry.getName(), path.getFileName().toString());
                methods.addAll(facts.methods());
                edges.addAll(facts.edges());
            }
        }
        return new BytecodeFacts(methods, edges);
    }

    private long countCyclicComponents(List<CallEdgeFact> edges) {
        Map<String, Set<String>> graph = new LinkedHashMap<>();
        for (CallEdgeFact edge : edges) {
            if (!"RESOLVED".equals(edge.resolution())) continue;
            graph.computeIfAbsent(edge.caller(), key -> new LinkedHashSet<>());
            graph.computeIfAbsent(edge.callee(), key -> new LinkedHashSet<>())
                    .add(edge.callee());
            graph.get(edge.caller()).add(edge.callee());
        }
        Set<String> visited = new HashSet<>();
        long cyclic = 0;
        for (String node : graph.keySet()) {
            if (visited.contains(node)) continue;
            Set<String> stack = new HashSet<>();
            if (hasCycle(node, graph, visited, stack)) cyclic++;
        }
        return cyclic;
    }

    private boolean hasCycle(String node, Map<String, Set<String>> graph,
                             Set<String> visited, Set<String> stack) {
        if (stack.contains(node)) return true;
        if (visited.contains(node)) return false;
        visited.add(node);
        stack.add(node);
        for (String child : graph.getOrDefault(node, Set.of())) {
            if (hasCycle(child, graph, visited, stack)) return true;
        }
        stack.remove(node);
        return false;
    }

    private long countDeadCodeCandidates(List<CallEdgeFact> edges, Set<String> methods) {
        Set<String> called = new LinkedHashSet<>();
        for (CallEdgeFact edge : edges) {
            if ("RESOLVED".equals(edge.resolution())) called.add(edge.callee());
        }
        long candidates = 0;
        for (String method : methods) {
            if (method.endsWith(".main") || method.endsWith(".run")
                    || method.contains(".execute") || method.contains(".handle")
                    || method.contains(".do")) continue;
            if (!called.contains(method)) candidates++;
        }
        return candidates;
    }

    private static String simpleMethodName(String qualified) {
        int separator = qualified.lastIndexOf('.');
        return separator >= 0 ? qualified.substring(separator + 1) : qualified;
    }

    private static boolean isJava(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".java");
    }

    private static boolean isClass(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".class");
    }

    private static boolean isArchive(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".jar") || name.endsWith(".war") || name.endsWith(".ear");
    }

    private boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) return true;
        }
        return false;
    }

    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private Map<String, String> readCheckpoint(Path checkpoint) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(checkpoint)) return values;
        try (BufferedReader reader = Files.newBufferedReader(checkpoint, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int separator = line.indexOf('\t');
                if (separator > 0) values.put(line.substring(0, separator),
                        line.substring(separator + 1));
            }
        }
        return values;
    }

    private Map<String, List<String>> readExistingFacts(Path jsonl) throws IOException {
        Map<String, List<String>> facts = new LinkedHashMap<>();
        if (!Files.exists(jsonl)) return facts;
        Pattern sourceFile = Pattern.compile("\"sourceFile\":\"(.*?)\"");
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = sourceFile.matcher(line);
                if (matcher.find()) {
                    facts.computeIfAbsent(matcher.group(1), key -> new ArrayList<>()).add(line);
                }
            }
        }
        return facts;
    }

    private static long countPreservedMethods(List<String> lines) {
        Set<String> methods = new LinkedHashSet<>();
        Pattern caller = Pattern.compile("\"caller\":\"(.*?)\"");
        Pattern callee = Pattern.compile("\"callee\":\"(.*?)\"");
        for (String line : lines) {
            Matcher callerMatcher = caller.matcher(line);
            if (callerMatcher.find()) methods.add(callerMatcher.group(1));
            Matcher calleeMatcher = callee.matcher(line);
            if (calleeMatcher.find()) methods.add(calleeMatcher.group(1));
        }
        return methods.size();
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
                    // Stream in bounded chunks.
                }
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
    }

    private static String toJson(CallEdgeFact edge) {
        return "\"caller\":\"" + escape(edge.caller())
                + "\",\"callee\":\"" + escape(edge.callee())
                + "\",\"line\":" + edge.line()
                + ",\"sourceFile\":\"" + escape(edge.sourceFile())
                + "\",\"resolution\":\"" + escape(edge.resolution())
                + "\",\"archiveName\":\"" + escape(edge.archiveName()) + "\"}";
    }

    private static String escape(String value) {
        if (value == null) return "";
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }

    private record JavaFacts(List<String> methods,
                             Map<String, String> methodFiles,
                             List<CallEdgeFact> edges) {
    }

    private record BytecodeFacts(List<String> methods, List<CallEdgeFact> edges) {
    }

    private static final class Totals {
        long javaFiles;
        long classFiles;
        long jarFiles;
        long methods;
        long resolvedEdges;
        long unresolvedEdges;
        long cyclicComponents;
        long deadCodeCandidates;
        long unchanged;
        long parseFailures;
    }
}

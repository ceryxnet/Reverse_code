package com.enterprise.discovery.parser.java.callgraph;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class CallGraphParser {
    private static final int BATCH_SIZE = 500;

    public CallGraphSummary parseBatch(List<Path> sources, Path sourceRoot,
                                       Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long javaFiles = 0;
        long classFiles = 0;
        long archiveFiles = 0;
        long methodCount = 0;
        long resolvedEdges = 0;
        long unresolvedEdges = 0;
        long cyclicComponents = 0;
        long deadCodeCandidates = 0;
        long parseFailures = 0;
        Set<String> knownMethods = new LinkedHashSet<>();
        Set<String> knownMethodNames = new LinkedHashSet<>();
        List<CallEdgeArtifact> edges = new ArrayList<>();

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sources.size());
                List<Path> batch = new ArrayList<>(sources.subList(start, end));
                for (Path source : batch) {
                    String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                    try {
                        String name = source.getFileName().toString().toLowerCase(Locale.ROOT);
                        if (name.endsWith(".java")) {
                            javaFiles++;
                            JavaFacts facts = parseJava(source, relative);
                            knownMethods.addAll(facts.methods());
                            addMethodNames(knownMethodNames, facts.methods());
                            edges.addAll(facts.edges());
                            methodCount += facts.methods().size();
                        } else if (name.endsWith(".class")) {
                            classFiles++;
                            BytecodeFacts facts = parseClass(Files.newInputStream(source),
                                    relative, "");
                            knownMethods.addAll(facts.methods());
                            addMethodNames(knownMethodNames, facts.methods());
                            edges.addAll(facts.edges());
                            methodCount += facts.methods().size();
                        } else if (name.endsWith(".jar") || name.endsWith(".war")
                                || name.endsWith(".ear")) {
                            archiveFiles++;
                            BytecodeFacts facts = parseArchive(source, relative);
                            knownMethods.addAll(facts.methods());
                            addMethodNames(knownMethodNames, facts.methods());
                            edges.addAll(facts.edges());
                            methodCount += facts.methods().size();
                        }
                    } catch (Exception exception) {
                        parseFailures++;
                        writer.write("{\"kind\":\"CALL_GRAPH_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                        writer.newLine();
                    }
                }
                batch.clear();
                System.gc();
            }

            Map<String, Set<String>> graph = new LinkedHashMap<>();
            for (CallEdgeArtifact edge : edges) {
                boolean resolved = knownMethods.contains(edge.calleeType() + "." + edge.calleeMethod())
                        || knownMethodNames.contains(edge.calleeMethod());
                String resolution = resolved ? "RESOLVED" : "UNRESOLVED";
                CallEdgeArtifact resolvedEdge = new CallEdgeArtifact(
                        edge.callerType(), edge.callerMethod(),
                        edge.calleeType(), edge.calleeMethod(),
                        edge.line(), edge.sourceFile(), resolution,
                        edge.archiveName(), edge.sha256());
                writer.write(toJson(resolvedEdge));
                writer.newLine();
                if (resolved) {
                    resolvedEdges++;
                    graph.computeIfAbsent(edge.callerType() + "." + edge.callerMethod(),
                            key -> new LinkedHashSet<>())
                            .add(edge.calleeType() + "." + edge.calleeMethod());
                } else {
                    unresolvedEdges++;
                }
            }
            cyclicComponents = countCycles(graph);
            deadCodeCandidates = countDeadCode(graph, knownMethods);
        }
        return new CallGraphSummary(javaFiles, classFiles, archiveFiles, methodCount,
                resolvedEdges, unresolvedEdges, cyclicComponents,
                deadCodeCandidates, parseFailures);
    }

    private static void addMethodNames(Set<String> names, Set<String> methods) {
        for (String method : methods) {
            int separator = method.lastIndexOf('.');
            names.add(separator >= 0 ? method.substring(separator + 1) : method);
        }
    }

    private JavaFacts parseJava(Path source, String relative) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(source);
        Set<String> methods = new LinkedHashSet<>();
        List<CallEdgeArtifact> edges = new ArrayList<>();
        String sha256 = Sha256.hash(source);
        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            String typeName = type.getFullyQualifiedName().orElse(type.getNameAsString());
            for (MethodDeclaration method : type.getMethods()) {
                String caller = typeName + "." + method.getNameAsString();
                methods.add(caller);
                for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                    String scope = call.getScope().map(Object::toString).orElse(typeName);
                    edges.add(new CallEdgeArtifact(typeName, method.getNameAsString(),
                            scope, call.getNameAsString(),
                            call.getBegin().map(position -> position.line).orElse(0),
                            relative, "PENDING", "", sha256));
                }
            }
        }
        return new JavaFacts(methods, edges);
    }

    private BytecodeFacts parseArchive(Path source, String relative) throws IOException {
        Set<String> methods = new LinkedHashSet<>();
        List<CallEdgeArtifact> edges = new ArrayList<>();
        String sha256 = Sha256.hash(source);
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(source))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.getName().endsWith(".class")) continue;
                BytecodeFacts facts = parseClass(zip, relative,
                        source.getFileName().toString());
                methods.addAll(facts.methods());
                edges.addAll(facts.edges().stream()
                        .map(edge -> new CallEdgeArtifact(
                                edge.callerType(), edge.callerMethod(),
                                edge.calleeType(), edge.calleeMethod(),
                                edge.line(), edge.sourceFile(), edge.resolution(),
                                edge.archiveName(), sha256)).toList());
            }
        }
        return new BytecodeFacts(methods, edges);
    }

    private BytecodeFacts parseClass(InputStream input, String sourceFile,
                                     String archiveName) throws IOException {
        Set<String> methods = new LinkedHashSet<>();
        List<CallEdgeArtifact> edges = new ArrayList<>();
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
                    public void visitMethodInsn(int opcode, String ownerName,
                                                String methodName,
                                                String methodDescriptor,
                                                boolean isInterface) {
                        edges.add(new CallEdgeArtifact(owner, name,
                                ownerName.replace('/', '.'), methodName,
                                0, sourceFile, "PENDING", archiveName,
                                ""));
                    }
                };
            }
        }, 0);
        return new BytecodeFacts(methods, edges);
    }

    private static long countCycles(Map<String, Set<String>> graph) {
        Set<String> visited = new LinkedHashSet<>();
        Set<String> active = new LinkedHashSet<>();
        long cycles = 0;
        for (String node : graph.keySet()) {
            if (hasCycle(node, graph, visited, active)) cycles++;
        }
        return cycles;
    }

    private static boolean hasCycle(String node, Map<String, Set<String>> graph,
                                    Set<String> visited, Set<String> active) {
        if (active.contains(node)) return true;
        if (visited.contains(node)) return false;
        visited.add(node);
        active.add(node);
        for (String child : graph.getOrDefault(node, Set.of())) {
            if (hasCycle(child, graph, visited, active)) return true;
        }
        active.remove(node);
        return false;
    }

    private static long countDeadCode(Map<String, Set<String>> graph,
                                      Set<String> methods) {
        Set<String> called = new LinkedHashSet<>();
        for (Set<String> targets : graph.values()) called.addAll(targets);
        long candidates = 0;
        for (String method : methods) {
            if (method.endsWith(".main") || method.endsWith(".run")
                    || method.contains(".execute") || method.contains(".handle")) continue;
            if (!called.contains(method)) candidates++;
        }
        return candidates;
    }

    private static String toJson(CallEdgeArtifact edge) {
        return "{\"kind\":\"CALL_EDGE\",\"callerType\":\"" + escape(edge.callerType())
                + "\",\"callerMethod\":\"" + escape(edge.callerMethod())
                + "\",\"calleeType\":\"" + escape(edge.calleeType())
                + "\",\"calleeMethod\":\"" + escape(edge.calleeMethod())
                + "\",\"line\":" + edge.line()
                + ",\"sourceFile\":\"" + escape(edge.sourceFile())
                + "\",\"resolution\":\"" + escape(edge.resolution())
                + "\",\"archiveName\":\"" + escape(edge.archiveName())
                + "\",\"sha256\":\"" + escape(edge.sha256()) + "\"}";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record JavaFacts(Set<String> methods, List<CallEdgeArtifact> edges) {
    }

    private record BytecodeFacts(Set<String> methods, List<CallEdgeArtifact> edges) {
    }
}

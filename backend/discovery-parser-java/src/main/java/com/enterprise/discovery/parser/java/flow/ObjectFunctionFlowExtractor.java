package com.enterprise.discovery.parser.java.flow;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

public final class ObjectFunctionFlowExtractor {
    private static final int MAX_DEPTH = 24;
    private static final int MAX_FLOWS = 50_000;
    private static final int MAX_CACHE_FILES = 24;
    private static final int SYMBOL_RESOLUTION_BUDGET = 10_000;
    private static final Pattern OBJECT_FUNCTION =
            Pattern.compile("^[A-Za-z0-9_]+\\.[A-Za-z0-9_]+$");
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ObjectFunctionFlowSummary extract(
            Path repositoryRoot, Path webFacts, Path outputJsonl) throws IOException {
        List<Path> javaFiles;
        ConfigCatalog config;
        try (var files = Files.walk(repositoryRoot)) {
            List<Path> all = files.filter(Files::isRegularFile).toList();
            javaFiles = all.stream()
                    .filter(file -> file.getFileName().toString()
                            .toLowerCase(Locale.ROOT).endsWith(".java"))
                    .sorted()
                    .toList();
            config = loadObjectFunctions(all.stream()
                    .filter(file -> file.getFileName().toString()
                            .equals("ObjectFunctionConfig.xml"))
                    .sorted()
                    .toList());
        }
        ParserState parserState = parserState(javaFiles);
        MethodIndex index = indexMethods(parserState, repositoryRoot, javaFiles);
        CorpusAnalysis corpus = analyzeCorpus(parserState, index, config);
        List<EntryPoint> entries = readEntries(webFacts);
        LinkedHashMap<String, ObjectFunctionFlowArtifact> flows = new LinkedHashMap<>();
        long reachable = 0;
        String repository = repositoryRoot.getFileName() == null
                ? repositoryRoot.toString() : repositoryRoot.getFileName().toString();
        for (EntryPoint entry : entries) {
            if (flows.size() >= MAX_FLOWS) break;
            List<MethodLocation> roots = locations(index, entry.entryClass(),
                    List.of(), entry.entryType());
            Deque<Traversal> queue = new ArrayDeque<>();
            for (MethodLocation root : roots) {
                queue.add(new Traversal(root, List.of(signature(root)), 0,
                        Set.of(signature(root))));
            }
            Set<String> visited = new LinkedHashSet<>();
            while (!queue.isEmpty() && flows.size() < MAX_FLOWS) {
                Traversal traversal = queue.removeFirst();
                String signature = signature(traversal.location());
                if (!visited.add(signature)) continue;
                reachable++;
                for (MethodFinding finding :
                        corpus.findings().getOrDefault(signature, List.of())) {
                    addFlow(repository, entry, finding.location(),
                            finding.line(), finding.extraction(),
                            traversal.path(), flows);
                }
                if (traversal.depth() >= MAX_DEPTH) continue;
                for (MethodLocation target :
                        corpus.calls().getOrDefault(signature, List.of())) {
                    String targetSignature = signature(target);
                    if (traversal.visited().contains(targetSignature)) continue;
                    List<String> path = new ArrayList<>(traversal.path());
                    path.add(targetSignature);
                    Set<String> targetVisited = new LinkedHashSet<>(traversal.visited());
                    targetVisited.add(targetSignature);
                    queue.addLast(new Traversal(target, List.copyOf(path),
                            traversal.depth() + 1, Set.copyOf(targetVisited)));
                }
            }
        }
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(
                outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (ObjectFunctionFlowArtifact flow : flows.values()) {
                writer.write(objectMapper.writeValueAsString(flow));
                writer.newLine();
            }
        }
        long resolved = flows.values().stream()
                .filter(flow -> OBJECT_FUNCTION.matcher(flow.objectFunction()).matches())
                .count();
        return new ObjectFunctionFlowSummary(javaFiles.size(), entries.size(),
                reachable, flows.size(), resolved, flows.size() - resolved,
                index.parseFailures() + corpus.parseFailures());
    }

    private CorpusAnalysis analyzeCorpus(
            ParserState state, MethodIndex index, ConfigCatalog config) {
        Map<String, List<MethodLocation>> calls = new LinkedHashMap<>();
        Map<String, List<MethodFinding>> findings = new LinkedHashMap<>();
        long failures = 0;
        Set<MethodLocation> locations = index.byType().values().stream()
                .flatMap(List::stream).collect(java.util.stream.Collectors
                        .toCollection(LinkedHashSet::new));
        for (MethodLocation location : locations) {
            MethodDeclaration method = parseMethod(state, index, location);
            if (method == null) {
                failures++;
                continue;
            }
            String caller = signature(location);
            for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                if (isObjectFunctionCall(call)
                        && !isConsumedByCreateRowSet(call, method)) {
                    Extraction extraction = resolveConfigCall(call, config);
                    if (OBJECT_FUNCTION.matcher(extraction.value()).matches()) {
                        findings.computeIfAbsent(caller, ignored -> new ArrayList<>())
                                .add(new MethodFinding(location, call.getBegin()
                                        .map(position -> position.line).orElse(0),
                                        extraction));
                    }
                }
                if (call.getNameAsString().equals("createRowSet")
                        && !call.getArguments().isEmpty()
                        && isBricContainerCall(call)) {
                    Extraction extraction = resolveExpression(
                            call.getArgument(0), method, config);
                    findings.computeIfAbsent(caller, ignored -> new ArrayList<>())
                            .add(new MethodFinding(location, call.getBegin()
                                    .map(position -> position.line).orElse(0),
                                    extraction == null
                                            ? new Extraction("", "UNRESOLVED",
                                                    "", null)
                                            : extraction));
                } else if (!isBoundaryCall(call)
                        && call.getBegin().isPresent()) {
                    calls.computeIfAbsent(caller, ignored -> new ArrayList<>())
                            .addAll(resolveTargets(state, index, location,
                                    method, call));
                }
            }
        }
        calls.replaceAll((ignored, targets) -> List.copyOf(new LinkedHashSet<>(targets)));
        return new CorpusAnalysis(calls, findings, failures);
    }

    private ParserState parserState(List<Path> javaFiles) throws IOException {
        Map<String, Path> roots = new LinkedHashMap<>();
        for (Path file : javaFiles) {
            try {
                CompilationUnit unit = StaticJavaParser.parse(file);
                String packageName = unit.getPackageDeclaration()
                        .map(declaration -> declaration.getNameAsString()).orElse("");
                Path root = file.getParent();
                if (!packageName.isBlank()) {
                    for (int index = 0; index < packageName.split("\\.").length; index++) {
                        root = root == null ? null : root.getParent();
                    }
                }
                if (root != null && Files.isDirectory(root)) {
                    roots.putIfAbsent(root.toString(), root);
                }
            } catch (Exception ignored) {
                // The full indexing pass records syntax failures.
            }
        }
        CombinedTypeSolver solver = new CombinedTypeSolver();
        solver.add(new ReflectionTypeSolver(false));
        for (Path root : roots.values().stream()
                .sorted(Comparator.comparing(Path::toString))
                .limit(512).toList()) {
            solver.add(new JavaParserTypeSolver(root));
        }
        ParserConfiguration configuration = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_6)
                .setSymbolResolver(new JavaSymbolSolver(solver));
        return new ParserState(new JavaParser(configuration));
    }

    private MethodIndex indexMethods(
            ParserState state, Path repositoryRoot, List<Path> javaFiles) {
        Map<String, List<MethodLocation>> byType = new LinkedHashMap<>();
        Map<String, List<MethodLocation>> byMethod = new LinkedHashMap<>();
        Map<String, Set<String>> implementors = new LinkedHashMap<>();
        long failures = 0;
        for (Path file : javaFiles) {
            try {
                CompilationUnit unit = state.parser().parse(file).getResult()
                        .orElseThrow();
                String source = repositoryRoot.relativize(file).toString()
                        .replace('\\', '/');
                for (ClassOrInterfaceDeclaration type :
                        unit.findAll(ClassOrInterfaceDeclaration.class)) {
                    String typeName = type.getFullyQualifiedName()
                            .orElse(type.getNameAsString());
                    type.getImplementedTypes().forEach(contract ->
                            implementors.computeIfAbsent(
                                    contract.getNameWithScope(),
                                    ignored -> new LinkedHashSet<>()).add(typeName));
                    type.getExtendedTypes().forEach(contract ->
                            implementors.computeIfAbsent(
                                    contract.getNameWithScope(),
                                    ignored -> new LinkedHashSet<>()).add(typeName));
                    for (MethodDeclaration method : type.getMethods()) {
                        MethodLocation location = new MethodLocation(
                                file, source, typeName, method.getNameAsString(),
                                method.getParameters().size(), method.getBegin()
                                        .map(position -> position.line).orElse(0),
                                !type.isInterface());
                        byType.computeIfAbsent(typeName, ignored -> new ArrayList<>())
                                .add(location);
                        byMethod.computeIfAbsent(method.getNameAsString(),
                                ignored -> new ArrayList<>()).add(location);
                    }
                }
            } catch (Exception ignored) {
                failures++;
            }
        }
        return new MethodIndex(byType, byMethod, implementors, failures,
                state.cache());
    }

    private List<EntryPoint> readEntries(Path webFacts) throws IOException {
        if (!Files.isRegularFile(webFacts)) return List.of();
        LinkedHashMap<String, EntryPoint> entries = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(webFacts)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonNode fact = objectMapper.readTree(line);
                String kind = fact.path("kind").asText("");
                EntryPoint entry;
                if ("STRUTS_ACTION".equals(kind)) {
                    entry = new EntryPoint("STRUTS_ACTION",
                            fact.path("actionPath").asText(fact.path("path").asText("")),
                            fact.path("actionType").asText(fact.path("type").asText("")),
                            fact.path("sourceFile").asText(""));
                } else if ("SERVLET".equals(kind)) {
                    entry = new EntryPoint("SERVLET",
                            fact.path("servletName").asText(""),
                            fact.path("servletClass").asText(""),
                            fact.path("sourceFile").asText(""));
                } else {
                    continue;
                }
                if (!entry.entryClass().isBlank()) {
                    entries.put(entry.entryType() + ":" + entry.entryClass()
                            + ":" + entry.entryName(), entry);
                }
            }
        }
        return List.copyOf(entries.values());
    }

    private ConfigCatalog loadObjectFunctions(
            List<Path> configFiles) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, String> sources = new LinkedHashMap<>();
        for (Path file : configFiles) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            try {
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                var builder = factory.newDocumentBuilder();
                builder.setEntityResolver((publicId, systemId) ->
                        new InputSource(new StringReader("")));
                Document document = builder.parse(file.toFile());
                NodeList entries = document.getElementsByTagName("*");
                for (int index = 0; index < entries.getLength(); index++) {
                    if (!(entries.item(index) instanceof Element element)
                            || !"entry".equals(localName(element))) continue;
                    String key = element.getAttribute("key").trim();
                    String value = element.getAttribute("value").trim();
                    if (!key.isBlank() && !value.isBlank()) {
                        if (!values.containsKey(key)) {
                            values.put(key, value);
                            sources.put(key, file.toString());
                        }
                    }
                }
            } catch (Exception exception) {
                throw new IOException("Unable to parse " + file, exception);
            }
        }
        return new ConfigCatalog(values, sources);
    }

    private boolean isConsumedByCreateRowSet(
            MethodCallExpr configCall, MethodDeclaration method) {
        if (configCall.findAncestor(MethodCallExpr.class)
                .filter(parent -> parent.getNameAsString().equals("createRowSet")
                        && parent.getArguments().contains(configCall))
                .isPresent()) {
            return true;
        }
        String variable = configCall.findAncestor(VariableDeclarator.class)
                .map(declaration -> declaration.getNameAsString()).orElse("");
        if (variable.isBlank()) return false;
        return method.findAll(MethodCallExpr.class).stream()
                .filter(call -> call.getNameAsString().equals("createRowSet"))
                .anyMatch(call -> call.getArguments().stream()
                        .limit(1)
                        .anyMatch(argument -> argument.isNameExpr()
                                && argument.asNameExpr().getNameAsString()
                                .equals(variable)));
    }

    private void addFlow(
            String repository, EntryPoint entry, MethodLocation location, int line,
            Extraction extraction, List<String> path,
            LinkedHashMap<String, ObjectFunctionFlowArtifact> flows) {
        String key = entry.entryType() + "|" + entry.entryClass() + "|"
                + location.type() + "|" + location.method() + "|" + line + "|"
                + extraction.value() + "|" + extraction.kind();
        String[] parts = extraction.value().split("\\.", 2);
        String object = parts.length == 2 ? parts[0] : "";
        String function = parts.length == 2 ? parts[1] : "";
        String hash = Sha256.hash(key);
        List<String> sourceRefs = entry.entrySource().isBlank()
                ? List.of(location.source())
                : List.of(entry.entrySource(), location.source());
        flows.putIfAbsent(key, new ObjectFunctionFlowArtifact(
                hash, repository, entry.entryType(), entry.entryName(), entry.entryClass(),
                extraction.value(), object, function, extraction.kind(),
                extraction.key(), extraction.configSource() == null ? ""
                        : extraction.configSource(),
                location.type(), location.method(), location.source(), line,
                path, sourceRefs, hash));
    }

    private MethodDeclaration parseMethod(
            ParserState state, MethodIndex index, MethodLocation location) {
        try {
            CompilationUnit unit = state.cache().computeIfAbsent(location.file(),
                    ignored -> {
                        try {
                            return parseUnit(state, location.file());
                        } catch (IOException exception) {
                            throw new IllegalStateException(exception);
                        }
                    });
            for (ClassOrInterfaceDeclaration type :
                    unit.findAll(ClassOrInterfaceDeclaration.class)) {
                String typeName = type.getFullyQualifiedName()
                        .orElse(type.getNameAsString());
                if (!typeName.equals(location.type())) continue;
                for (MethodDeclaration method : type.getMethods()) {
                    if (method.getNameAsString().equals(location.method())
                            && method.getParameters().size() == location.arity()
                            && method.getBegin().map(position -> position.line)
                            .orElse(0) == location.line()) return method;
                }
            }
        } catch (Exception ignored) {
            // Broken legacy source is retained as an unresolved traversal edge.
        }
        return null;
    }

    private static CompilationUnit parseUnit(ParserState state, Path file)
            throws IOException {
        return state.parser().parse(file).getResult().orElseThrow();
    }

    private List<MethodLocation> resolveTargets(
            ParserState state, MethodIndex index, MethodLocation caller,
            MethodDeclaration method, MethodCallExpr call) {
        if (call.getScope().isEmpty()) {
            List<MethodLocation> local = locations(
                    index, caller.type(), call.getNameAsString(),
                    call.getArguments().size());
            if (!local.isEmpty()) return local;
        } else {
            String type = scopeType(state, call.getScope().orElseThrow(), method);
            List<MethodLocation> resolvedByAst = resolveByDeclaredType(
                    index, type, call.getNameAsString(), call.getArguments().size());
            if (!resolvedByAst.isEmpty()) return resolvedByAst;
        }

        if (!state.trySymbolResolution()) return List.of();
        try {
            var resolved = call.resolve();
            return resolveByDeclaredType(
                    index, resolved.declaringType().getQualifiedName(),
                    call.getNameAsString(), call.getArguments().size());
        } catch (RuntimeException | StackOverflowError ignored) {
            return List.of();
        }
    }

    private static List<MethodLocation> resolveByDeclaredType(
            MethodIndex index, String type, String method, int arity) {
        if (type.isBlank()) return List.of();
        List<MethodLocation> exact = locations(index, type, method, arity);
        List<MethodLocation> concrete = exact.stream()
                .filter(MethodLocation::concrete).toList();
        if (!concrete.isEmpty()) return concrete;
        List<MethodLocation> implementations =
                implementationLocations(index, type, method, arity);
        if (!implementations.isEmpty()) return implementations;
        return locationsBySimpleType(index, simpleName(type), method, arity)
                .stream().filter(MethodLocation::concrete).toList();
    }

    private static String scopeType(
            ParserState state, Expression scope, MethodDeclaration method) {
        if (scope.isNameExpr()) {
            String variable = scope.asNameExpr().getNameAsString();
            String declaredType = method.findAll(VariableDeclarator.class).stream()
                    .filter(declaration -> declaration.getNameAsString().equals(variable))
                    .map(VariableDeclarator::getTypeAsString)
                    .findFirst().orElse("");
            if (!declaredType.isBlank()) return declaredType;
            String parameterType = method.getParameters().stream()
                    .filter(parameter -> parameter.getNameAsString().equals(variable))
                    .map(parameter -> parameter.getTypeAsString())
                    .findFirst().orElse("");
            if (!parameterType.isBlank()) return parameterType;
            String fieldType = method.findAncestor(ClassOrInterfaceDeclaration.class)
                    .map(type -> type.getFields().stream()
                            .flatMap(field -> field.getVariables().stream())
                            .filter(field -> field.getNameAsString().equals(variable))
                            .map(VariableDeclarator::getTypeAsString)
                            .findFirst().orElse(""))
                    .orElse("");
            if (!fieldType.isBlank()) return fieldType;
        }
        if (!state.trySymbolResolution()) return "";
        try {
            return scope.calculateResolvedType().describe();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private boolean isBricContainerCall(MethodCallExpr call) {
        return call.getScope().map(scope -> {
            try {
                ResolvedType type = scope.calculateResolvedType();
                return type.describe().endsWith(".BricContainer")
                        || "BricContainer".equals(type.describe());
            } catch (RuntimeException ignored) {
                return scope.isNameExpr()
                        && call.findAncestor(MethodDeclaration.class)
                        .map(method -> method.findAll(VariableDeclarator.class)
                                .stream().anyMatch(variable ->
                                        variable.getNameAsString().equals(
                                                scope.asNameExpr().getNameAsString())
                                                && variable.getTypeAsString()
                                                .endsWith("BricContainer")))
                        .orElse(false);
            }
        }).orElse(false);
    }

    private Extraction resolveExpression(
            Expression expression, MethodDeclaration method,
            ConfigCatalog config) {
        Expression candidate = expression;
        Set<String> visited = new LinkedHashSet<>();
        for (int depth = 0; depth < 16; depth++) {
            if (candidate.isStringLiteralExpr()) {
                String value = candidate.asStringLiteralExpr().asString();
                return new Extraction(value, "LITERAL", "", null);
            }
            if (candidate.isMethodCallExpr()
                    && isObjectFunctionCall(candidate.asMethodCallExpr())) {
                return resolveConfigCall(candidate.asMethodCallExpr(), config);
            }
            if (!candidate.isNameExpr()) break;
            String name = candidate.asNameExpr().getNameAsString();
            if (!visited.add(name)) break;
            Expression assignment = latestAssignment(method, name,
                    candidate.getBegin().map(position -> position.line).orElse(Integer.MAX_VALUE));
            if (assignment == null) {
                assignment = method.findAll(VariableDeclarator.class).stream()
                        .filter(variable -> variable.getNameAsString().equals(name))
                        .map(VariableDeclarator::getInitializer)
                        .flatMap(java.util.Optional::stream)
                        .findFirst().orElse(null);
            }
            if (assignment == null) break;
            candidate = assignment;
        }
        return null;
    }

    private Expression latestAssignment(
            MethodDeclaration method, String variable, int beforeLine) {
        return method.findAll(AssignExpr.class).stream()
                .filter(assignment -> assignment.getTarget().isNameExpr())
                .filter(assignment -> assignment.getTarget().asNameExpr()
                        .getNameAsString().equals(variable))
                .filter(assignment -> assignment.getBegin()
                        .map(position -> position.line <= beforeLine).orElse(true))
                .max(Comparator.comparingInt(assignment -> assignment.getBegin()
                        .map(position -> position.line).orElse(0)))
                .map(AssignExpr::getValue).orElse(null);
    }

    private Extraction resolveConfigCall(
            MethodCallExpr call, ConfigCatalog config) {
        if (!isObjectFunctionCall(call) || call.getArguments().isEmpty()) {
            return new Extraction("", "UNRESOLVED", "", null);
        }
        Expression argument = call.getArgument(0);
        if (!argument.isStringLiteralExpr()) {
            return new Extraction("", "CONFIG_UNRESOLVED", "", null);
        }
        String key = argument.asStringLiteralExpr().asString();
        String configured = config.values().get(key);
        String method = call.getNameAsString();
        if (configured == null) {
            return new Extraction("", "CONFIG_MISSING", key, null);
        }
        String value = configured;
        String selected = value;
        if (value.contains("/")) {
            String[] variants = value.split("/");
            selected = method.endsWith("OUT") && variants.length > 1
                    ? variants[1] : variants[0];
        }
        return new Extraction(selected, "XML", key, config.sources().get(key));
    }

    private static boolean isObjectFunctionCall(MethodCallExpr call) {
        return call.getNameAsString().equals("getObjectFunctionIN")
                || call.getNameAsString().equals("getObjectFunctionOUT");
    }

    private static boolean isBoundaryCall(MethodCallExpr call) {
        return call.getNameAsString().equals("createRowSet")
                || isObjectFunctionCall(call);
    }

    private static boolean lineOrdered(MethodCallExpr call) {
        return call.getBegin().isPresent();
    }

    private static String localName(Element element) {
        String local = element.getLocalName();
        return local == null ? element.getNodeName() : local;
    }

    private static List<MethodLocation> locations(
            MethodIndex index, String type, List<String> methods, String entryType) {
        List<MethodLocation> candidates = index.byType().getOrDefault(type, List.of());
        if (methods.isEmpty()) {
            if ("SERVLET".equals(entryType)) {
                Set<String> lifecycle = Set.of("service", "doGet", "doPost",
                        "doPut", "doDelete", "doOptions", "init", "destroy");
                return candidates.stream().filter(location ->
                        lifecycle.contains(location.method())).toList();
            }
            List<MethodLocation> actionEntries = candidates.stream()
                    .filter(location -> Set.of("execute", "perform", "dispatch")
                            .contains(location.method()))
                    .toList();
            if (!actionEntries.isEmpty()) return actionEntries;
            return candidates;
        }

        return candidates.stream()
                .filter(location -> methods.contains(location.method())).toList();
    }

    private static List<MethodLocation> implementationLocations(
            MethodIndex index, String contract, String method, int arity) {
        String simple = simpleName(contract);
        Set<String> types = new LinkedHashSet<>();
        index.implementors().forEach((implemented, candidates) -> {
            if (implemented.equals(contract)
                    || simpleName(implemented).equals(simple)) {
                types.addAll(candidates);
            }
        });
        return index.byMethod().getOrDefault(method, List.of()).stream()
                .filter(MethodLocation::concrete)
                .filter(location -> location.arity() == arity)
                .filter(location -> types.contains(location.type())
                        || types.stream().anyMatch(type ->
                                simpleName(type).equals(simpleName(location.type()))))
                .limit(48)
                .toList();
    }

    private static String simpleName(String type) {
        int separator = type.lastIndexOf('.');
        return separator < 0 ? type : type.substring(separator + 1);
    }

    private static List<MethodLocation> locations(
            MethodIndex index, String type, String method, int arity) {
        return index.byType().getOrDefault(type, List.of()).stream()
                .filter(location -> location.method().equals(method)
                        && location.arity() == arity)
                .toList();
    }

    private static List<MethodLocation> locationsBySimpleType(
            MethodIndex index, String simpleType, String method, int arity) {
        return index.byMethod().getOrDefault(method, List.of()).stream()
                .filter(location -> location.arity() == arity)
                .filter(location -> location.type().endsWith("." + simpleType)
                        || location.type().equals(simpleType))
                .limit(20)
                .toList();
    }

    private static String signature(MethodLocation location) {
        return location.type() + "." + location.method() + "(" + location.arity() + ")";
    }

    private record EntryPoint(String entryType, String entryName,
                              String entryClass, String entrySource) {}
    private record MethodLocation(Path file, String source, String type,
                                  String method, int arity, int line,
                                  boolean concrete) {}
    private record MethodIndex(Map<String, List<MethodLocation>> byType,
                               Map<String, List<MethodLocation>> byMethod,
                               Map<String, Set<String>> implementors,
                               long parseFailures,
                               LinkedHashMap<Path, CompilationUnit> cache) {}
    private record MethodFinding(MethodLocation location, int line,
                                 Extraction extraction) {}
    private record CorpusAnalysis(
            Map<String, List<MethodLocation>> calls,
            Map<String, List<MethodFinding>> findings,
            long parseFailures) {}
    private record Traversal(MethodLocation location, List<String> path,
                             int depth, Set<String> visited) {}
    private record ConfigCatalog(Map<String, String> values,
                                 Map<String, String> sources) {}
    private record Extraction(String value, String kind, String key,
                              String configSource) {}

    private static final class ParserState {
        private final JavaParser parser;
        private final LinkedHashMap<Path, CompilationUnit> cache =
                new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(
                            Map.Entry<Path, CompilationUnit> eldest) {
                        return size() > MAX_CACHE_FILES;
                    }
                };
        private final AtomicInteger symbolResolutionBudget =
                new AtomicInteger(SYMBOL_RESOLUTION_BUDGET);

        private ParserState(JavaParser parser) {
            this.parser = parser;
        }

        private JavaParser parser() { return parser; }
        private LinkedHashMap<Path, CompilationUnit> cache() { return cache; }
        private boolean trySymbolResolution() {
            return symbolResolutionBudget.getAndUpdate(
                    remaining -> Math.max(0, remaining - 1)) > 0;
        }
    }
}

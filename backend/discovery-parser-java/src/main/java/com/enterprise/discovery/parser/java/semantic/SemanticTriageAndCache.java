package com.enterprise.discovery.parser.java.semantic;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;

public final class SemanticTriageAndCache {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private final SemanticExtractionConfig config;
    private final HttpClient httpClient;
    private int consecutiveFailures;
    private Instant circuitOpenUntil = Instant.EPOCH;

    public SemanticTriageAndCache(SemanticExtractionConfig config) {
        this.config = config;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(config.timeout())
                .build();
    }

    public SemanticExtractionSummary extract(Path sourceRoot, Path outputDirectory) throws Exception {
        return extract(sourceRoot, outputDirectory, SemanticExtractionScope.all());
    }

    public SemanticExtractionSummary extract(
            Path sourceRoot, Path outputDirectory,
            SemanticExtractionScope scope) throws Exception {
        return extract(sourceRoot, outputDirectory, scope,
                new AtomicBoolean(), ignored -> { });
    }

    public SemanticExtractionSummary extract(
            Path sourceRoot, Path outputDirectory,
            SemanticExtractionScope scope, AtomicBoolean cancelRequested,
            LongConsumer progress) throws Exception {
        Files.createDirectories(outputDirectory);
        validateNode();
        Path cachePath = outputDirectory.resolve("semantic-response-cache.jsonl");
        Map<String, String> cache = readCache(cachePath);
        TriageResult triage = triage(sourceRoot, cancelRequested);
        List<SemanticCandidateArtifact> scopedCandidates =
                scope.sourceFile().isBlank()
                        && scope.packagePrefix().isBlank()
                        && scope.module().isBlank()
                        ? triage.candidates()
                        : manuallyScopedCandidates(sourceRoot, scope);
        List<SemanticCandidateArtifact> selected = scopedCandidates.stream()
                .filter(scope::matches)
                .skip(scope.offset())
                .limit(scope.limit())
                .toList();
        Path findingsPath = outputDirectory.resolve(scope.fileName());
        if (selected.isEmpty()) {
            return new SemanticExtractionSummary(
                    0, triage.excluded(), 0, 0, 0, 0, 0);
        }

        long cacheHits = 0;
        long inferenceCalls = 0;
        long failures = 0;
        long circuitOpen = 0;
        long payloadBytes = 0;

        try (BufferedWriter findingsWriter = Files.newBufferedWriter(findingsPath,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING);
             BufferedWriter cacheWriter = Files.newBufferedWriter(cachePath,
                     StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                     StandardOpenOption.APPEND)) {
            for (SemanticCandidateArtifact candidate : selected) {
                if (cancelRequested.get() || Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Semantic AI extraction cancelled");
                }
                String prompt = buildPrompt(candidate);
                if (prompt.length() > config.maxPayloadCharacters()) {
                    prompt = prompt.substring(0, config.maxPayloadCharacters());
                }
                payloadBytes += prompt.getBytes(StandardCharsets.UTF_8).length;
                String promptKey = Sha256.hash(
                        prompt + "\n" + config.provider().value()
                                + "\n" + config.modelName());
                String response = cache.get(promptKey);
                if (response != null) {
                    cacheHits++;
                } else {
                    if (Instant.now().isBefore(circuitOpenUntil)) {
                        circuitOpen++;
                        continue;
                    }
                    inferenceCalls++;
                    try {
                        response = callNode(prompt);
                        consecutiveFailures = 0;
                        if (!response.isBlank()) {
                            cache.put(promptKey, response);
                            cacheWriter.write(OBJECT_MAPPER.writeValueAsString(
                                    Map.of(
                                            "promptKey", promptKey,
                                            "modelName", config.modelName(),
                                            "response", response,
                                            "status", "SUCCEEDED",
                                            "timestamp", Instant.now().toString())));
                            cacheWriter.newLine();
                        }
                    } catch (Exception exception) {
                        if (exception instanceof InterruptedException
                                || cancelRequested.get()
                                || Thread.currentThread().isInterrupted()) {
                            throw new InterruptedException(
                                    "Semantic AI extraction cancelled");
                        }
                        failures++;
                        consecutiveFailures++;
                        if (consecutiveFailures >= config.circuitFailureThreshold()) {
                            circuitOpenUntil = Instant.now().plus(config.circuitOpenDuration());
                        }
                        response = "";
                    }
                }
                SemanticFindingArtifact finding = new SemanticFindingArtifact(
                        promptKey, config.modelName(), candidate.sourceFile(),
                        candidate.declaringType(), candidate.methodName(), candidate.line(),
                        candidate.triageReason(),
                        response == null || response.isBlank() ? "FAILED" : "SUCCEEDED",
                        response == null ? "" : response, Instant.now().toString());
                findingsWriter.write(toFindingJson(finding));
                findingsWriter.newLine();
                progress.accept(inferenceCalls + cacheHits + failures + circuitOpen);
            }
        }
        if (inferenceCalls > 0 && cacheHits == 0 && failures >= inferenceCalls) {
            throw new IOException(
                    "AI Node is unreachable or rejected every request: "
                            + config.aiNodeUrl()
                            + " (" + failures + " failed inference calls)");
        }
        return new SemanticExtractionSummary(selected.size(),
                triage.excluded(), cacheHits, inferenceCalls, failures,
                circuitOpen, payloadBytes);
    }

    public List<SemanticCandidateSummary> candidates(
            Path sourceRoot, SemanticExtractionScope scope) throws IOException {
        List<SemanticCandidateArtifact> scopedCandidates =
                scope.sourceFile().isBlank()
                        && scope.packagePrefix().isBlank()
                        && scope.module().isBlank()
                        ? triage(sourceRoot).candidates()
                        : manuallyScopedCandidates(sourceRoot, scope);
        return scopedCandidates.stream()
                .filter(scope::matches)
                .skip(scope.offset())
                .limit(scope.limit())
                .map(SemanticCandidateSummary::from)
                .toList();
    }

    private static List<SemanticCandidateArtifact> manuallyScopedCandidates(
            Path sourceRoot, SemanticExtractionScope scope) throws IOException {
        if (scope.sourceFile().isBlank()) {
            List<SemanticCandidateArtifact> result = new ArrayList<>();
            try (var walk = Files.walk(sourceRoot)) {
                for (Path source : (Iterable<Path>) walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString()
                                .toLowerCase(Locale.ROOT).endsWith(".java"))
                        .filter(path -> !isExcluded(sourceRoot, path))
                        .filter(path -> sourceMatchesDirectoryScope(
                                sourceRoot, path, scope))::iterator) {
                    result.addAll(fileCandidates(sourceRoot, source));
                }
            }
            return result;
        }
        Path root = sourceRoot.toAbsolutePath().normalize();
        Path source = sourceRoot.resolve(scope.sourceFile())
                .toAbsolutePath().normalize();
        if (!source.startsWith(root) || !Files.isRegularFile(source)) {
            try (var walk = Files.walk(sourceRoot)) {
                source = walk.filter(Files::isRegularFile)
                        .filter(path -> sourceRoot.relativize(path).toString()
                                .replace('\\', '/')
                                .equalsIgnoreCase(scope.sourceFile()))
                        .findFirst()
                        .orElseThrow(() -> new IOException(
                                "Selected Java source file was not found: "
                                        + scope.sourceFile()));
            }
        }
        return fileCandidates(sourceRoot, source);
    }

    private static boolean sourceMatchesDirectoryScope(
            Path sourceRoot, Path source, SemanticExtractionScope scope) {
        String relative = sourceRoot.relativize(source)
                .toString().replace('\\', '/');
        return (scope.domain().isBlank()
                || SemanticExtractionScope.domainFor(relative)
                        .equalsIgnoreCase(scope.domain()))
                && (scope.module().isBlank()
                || SemanticExtractionScope.moduleFor(relative)
                        .equalsIgnoreCase(scope.module()));
    }

    private static List<SemanticCandidateArtifact> fileCandidates(
            Path sourceRoot, Path source) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(source);
        String relative = sourceRoot.relativize(source)
                .toString().replace('\\', '/');
        List<SemanticCandidateArtifact> result = new ArrayList<>();
        for (ClassOrInterfaceDeclaration type
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            String declaringType = type.getFullyQualifiedName()
                    .orElse(type.getNameAsString());
            for (MethodDeclaration method : type.getMethods()) {
                String name = method.getNameAsString();
                String sourceText = method.toString();
                if (isBoilerplate(name)
                        || declaringType.toLowerCase(Locale.ROOT).contains("dto")
                        || isLoggingOnly(method.getBody()
                                .map(Object::toString).orElse(""))) {
                    continue;
                }
                result.add(new SemanticCandidateArtifact(
                        relative, declaringType, name,
                        method.getDeclarationAsString(false, false, true),
                        method.getBegin().map(position -> position.line).orElse(0),
                        mccabe(method),
                        method.getAnnotations().stream()
                                .map(annotation -> annotation.getNameAsString())
                                .toList(),
                        bound(sourceText), candidateReason(
                                declaringType, method, sourceText, mccabe(method))));
            }
        }
        return result;
    }

    public List<SemanticDomainSummary> domains(Path sourceRoot) throws IOException {
        Map<String, List<SemanticCandidateArtifact>> candidateGroups =
                triage(sourceRoot).candidates().stream()
                .collect(Collectors.groupingBy(candidate ->
                        SemanticExtractionScope.domainFor(candidate.sourceFile())
                                + "\0"
                                + SemanticExtractionScope.moduleFor(candidate.sourceFile()),
                        TreeMap::new, Collectors.toList()));
        Map<String, List<SemanticJavaSourceSummary>> sourceGroups =
                javaSources(sourceRoot).stream()
                        .collect(Collectors.groupingBy(source ->
                                SemanticExtractionScope.domainFor(source.sourceFile())
                                        + "\0"
                                        + SemanticExtractionScope.moduleFor(source.sourceFile()),
                                TreeMap::new, Collectors.toList()));
        java.util.TreeSet<String> groupKeys = new java.util.TreeSet<>(sourceGroups.keySet());
        groupKeys.addAll(candidateGroups.keySet());
        List<SemanticDomainSummary> result = new ArrayList<>();
        for (String groupKey : groupKeys) {
            String[] key = groupKey.split("\0", -1);
            List<SemanticCandidateArtifact> candidates =
                    candidateGroups.getOrDefault(groupKey, List.of());
            List<SemanticJavaSourceSummary> javaSources =
                    sourceGroups.getOrDefault(groupKey, List.of());
            List<String> packages = candidates.stream()
                    .map(candidate -> packageName(candidate.declaringType()))
                    .filter(packageName -> !packageName.isBlank())
                    .distinct()
                    .sorted()
                    .toList();
            if (packages.isEmpty()) {
                packages = javaSources.stream()
                        .flatMap(source -> source.classes().stream())
                        .map(SemanticTriageAndCache::packageName)
                        .filter(packageName -> !packageName.isBlank())
                        .distinct()
                        .sorted()
                        .toList();
            }
            Map<String, Long> reasons = candidates.stream()
                    .collect(Collectors.groupingBy(
                            SemanticCandidateArtifact::triageReason,
                            TreeMap::new, Collectors.counting()));
            result.add(new SemanticDomainSummary(
                    key[0], key[1], candidates.size(), reasons, packages,
                    javaSources));
        }
        return result;
    }

    private static List<SemanticJavaSourceSummary> javaSources(Path sourceRoot)
            throws IOException {
        List<SemanticJavaSourceSummary> result = new ArrayList<>();
        try (var walk = Files.walk(sourceRoot)) {
            for (Path source : (Iterable<Path>) walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString()
                            .toLowerCase(Locale.ROOT).endsWith(".java"))
                    .filter(path -> !isExcluded(sourceRoot, path))::iterator) {
                String relative = sourceRoot.relativize(source)
                        .toString().replace('\\', '/');
                CompilationUnit unit = StaticJavaParser.parse(source);
                List<String> classes = unit.findAll(
                                ClassOrInterfaceDeclaration.class).stream()
                        .map(type -> type.getFullyQualifiedName()
                                .orElse(type.getNameAsString()))
                        .filter(SemanticTriageAndCache::isEjbClass)
                        .distinct()
                        .sorted()
                        .toList();
                if (!classes.isEmpty()) {
                    result.add(new SemanticJavaSourceSummary(relative, classes));
                }
            }
        }
        result.sort((left, right) -> left.sourceFile()
                .compareToIgnoreCase(right.sourceFile()));
        return result;
    }

    private static boolean isEjbClass(String className) {
        return className.toLowerCase(Locale.ROOT).matches(
                "(?s)(?:^|.*\\.)ejb\\..*");
    }

    private static String packageName(String type) {
        int separator = type.lastIndexOf('.');
        return separator < 0 ? "" : type.substring(0, separator);
    }

    private TriageResult triage(Path sourceRoot) throws IOException {
        try {
            return triage(sourceRoot, new AtomicBoolean());
        } catch (InterruptedException exception) {
            throw new IOException(exception);
        }
    }

    private TriageResult triage(Path sourceRoot, AtomicBoolean cancelRequested)
            throws IOException, InterruptedException {
        List<SemanticCandidateArtifact> candidates = new ArrayList<>();
        long excluded = 0;
        if (!Files.isDirectory(sourceRoot)) {
            throw new IllegalArgumentException("Source root is not a directory");
        }
        try (var walk = Files.walk(sourceRoot)) {
            for (Path source : (Iterable<Path>) walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".java"))
                    .filter(path -> !isExcluded(sourceRoot, path))::iterator) {
                if (cancelRequested.get() || Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Semantic AI extraction cancelled");
                }
                CompilationUnit unit = StaticJavaParser.parse(source);
                String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
                    String declaringType = type.getFullyQualifiedName().orElse(type.getNameAsString());
                    for (MethodDeclaration method : type.getMethods()) {
                        if (cancelRequested.get()
                                || Thread.currentThread().isInterrupted()) {
                            throw new InterruptedException(
                                    "Semantic AI extraction cancelled");
                        }
                        String name = method.getNameAsString();
                        long complexity = mccabe(method);
                        String sourceText = method.toString();
                        boolean dbAccess = sourceText.matches(
                                "(?is).*\\b(Statement|PreparedStatement|CallableStatement|executeQuery|executeUpdate|execute|CALL|SELECT|INSERT|UPDATE|DELETE|MERGE)\\b.*");
                        boolean boilerplate = isBoilerplate(name);
                        String lowerType = declaringType.toLowerCase(Locale.ROOT);
                        boolean ejbBusiness = isEjbClass(declaringType);
                        boolean dtoOnly = lowerType.contains("dto");
                        boolean loggingOnly = isLoggingOnly(method.getBody()
                                .map(Object::toString).orElse(""));
                        if (boilerplate || dtoOnly || loggingOnly) {
                            excluded++;
                            continue;
                        }
                        if (!ejbBusiness && complexity <= 2 && !dbAccess
                                && method.getAnnotations().isEmpty()) {
                            excluded++;
                            continue;
                        }
                        String reason = candidateReason(
                                declaringType, method, sourceText, complexity);
                        candidates.add(new SemanticCandidateArtifact(
                                relative, declaringType, name,
                                method.getDeclarationAsString(false, false, true),
                                method.getBegin().map(position -> position.line).orElse(0),
                                complexity,
                                method.getAnnotations().stream()
                                        .map(annotation -> annotation.getNameAsString()).toList(),
                                bound(sourceText), reason));
                    }
                }
            }
        }
        return new TriageResult(candidates, excluded);
    }

    private static boolean isBoilerplate(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("get") || lower.startsWith("set")
                || lower.startsWith("is") || lower.equals("tostring")
                || lower.equals("equals") || lower.equals("hashcode");
    }

    private static boolean isLoggingOnly(String source) {
        String withoutLogging = source
                .replaceAll("(?m)//.*$", "")
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll(
                        "(?is)\\b(LOG|LOGGER|log)\\.(?:debug|info|warn|error|trace|finer|fine|severe)\\s*\\([^;]*\\);?",
                        "")
                .replaceAll(
                        "(?s)\\bif\\s*\\(\\s*(?:LOG|LOGGER|log)\\.(?:isDebugEnabled|isInfoEnabled|isTraceEnabled)\\s*\\(\\s*\\)\\s*\\)\\s*\\{?\\s*\\}?",
                        "")
                .replaceAll("[\\s{}();]+", "");
        return !source.replaceAll("[\\s{}();]+", "").isEmpty()
                && withoutLogging.isEmpty();
    }

    private static String candidateReason(
            String declaringType, MethodDeclaration method,
            String source, long complexity) {
        if (source.matches(
                "(?is).*\\b(Statement|PreparedStatement|CallableStatement|executeQuery|executeUpdate|execute|CALL|SELECT|INSERT|UPDATE|DELETE|MERGE)\\b.*")) {
            return "DB_ACCESS";
        }
        if (isEjbClass(declaringType)) return "EJB_BUSINESS";
        if (complexity > 2) return "COMPLEXITY";
        if (!method.getAnnotations().isEmpty()) return "ANNOTATED_BUSINESS";
        return "MANUAL_SELECTION";
    }

    private static long mccabe(MethodDeclaration method) {
        long complexity = 1;
        complexity += method.findAll(com.github.javaparser.ast.stmt.IfStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.ForStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.ForEachStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.WhileStmt.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.SwitchEntry.class).size();
        complexity += method.findAll(com.github.javaparser.ast.stmt.CatchClause.class).size();
        complexity += method.findAll(com.github.javaparser.ast.expr.ConditionalExpr.class).size();
        return complexity;
    }

    private static boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals("target") || name.equals("build")
                    || name.equals("node_modules") || name.equals(".git")) return true;
        }
        return false;
    }

    private static String bound(String source) {
        return source.length() <= 6000 ? source : source.substring(0, 6000);
    }

    private String buildPrompt(SemanticCandidateArtifact candidate) {
        return "Analyze the method and return a concise evidence-grounded business "
                + "interpretation using exactly these Markdown chapters:\n"
                + "## Scopo\n"
                + "## Regole di business\n"
                + "## Validazioni\n"
                + "## Autorizzazioni\n"
                + "## Calcoli e formule\n"
                + "## Esito\n"
                + "## Evidenze nel sorgente\n"
                + "## Limiti e punti non verificati\n"
                + "Use bullet lists under every chapter; use plain text or '-' bullets, "
                + "not JSON. State 'Nessuna evidenza' when a chapter is not supported. "
                + "Do not invent rules, technology concepts, dependencies or outcomes. "
                + "Reference only the supplied source and preserve Java/DB2 traceability. "
                + "SOURCE_FILE=" + candidate.sourceFile()
                + " DECLARING_TYPE=" + candidate.declaringType()
                + " METHOD=" + candidate.signature()
                + " LINE=" + candidate.line()
                + " TRIAGE=" + candidate.triageReason()
                + "\nSOURCE:\n" + candidate.excerpt();
    }

    private String callNode(String prompt) throws Exception {
        int attempt = 0;
        while (true) {
            attempt++;
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(AiNodeProvider.normalizeBaseUrl(config.aiNodeUrl())
                                    + "/v1/chat/completions"))
                    .timeout(config.timeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            OBJECT_MAPPER.writeValueAsString(Map.of(
                                    "model", config.modelName(),
                                    "messages", List.of(
                                            Map.of("role", "system",
                                                    "content", "You are a legacy business analyst. Follow the requested Markdown chapter structure exactly, return only that analysis, and never invent evidence."),
                                            Map.of("role", "user", "content", prompt)),
                                    "temperature", 0,
                                    "stream", false)),
                            StandardCharsets.UTF_8))
                    .build();
            try {
                HttpResponse<String> response =
                        httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    JsonNode root = OBJECT_MAPPER.readTree(response.body());
                    JsonNode content = root.path("choices")
                            .path(0).path("message").path("content");
                    if (!content.isMissingNode()) return content.asText();
                    JsonNode legacyResponse = root.path("response");
                    return legacyResponse.isMissingNode()
                            ? response.body()
                            : legacyResponse.asText();
                }
            } catch (IOException | InterruptedException exception) {
                if (attempt >= config.maxAttempts()) throw exception;
            }
            if (attempt >= config.maxAttempts()) {
                throw new IOException("AI Node request failed after " + attempt + " attempts");
            }
            Thread.sleep(Math.min(1000L * (1L << (attempt - 1)), 30000L));
        }
    }

    private void validateNode() throws IOException, InterruptedException {
        URI endpoint = URI.create(config.provider().modelsEndpoint(config.aiNodeUrl()));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        HttpClient validationClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpResponse<String> response;
        try {
            response = validationClient.send(
                    request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException exception) {
            throw new IOException("Unable to connect to AI Node at "
                    + config.aiNodeUrl()
                    + ". Verify the server is running and listening on 0.0.0.0 "
                    + "or has 'Serve on Local Network' enabled.", exception);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("AI Node validation returned HTTP "
                    + response.statusCode() + " from " + endpoint);
        }
        List<String> models = config.provider().extractModelNames(
                OBJECT_MAPPER.readTree(response.body()));
        if (!models.contains(config.modelName())) {
            throw new IOException("AI model '" + config.modelName()
                    + "' is not available at " + config.aiNodeUrl()
                    + ". Load or install the model in "
                    + config.provider().value() + " and retry.");
        }
    }

    private Map<String, String> readCache(Path cachePath) throws IOException {
        Map<String, String> cacheEntries = new LinkedHashMap<>();
        if (!Files.exists(cachePath)) return cacheEntries;
        try (BufferedReader reader = Files.newBufferedReader(cachePath, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher key = Pattern.compile("\"promptKey\":\"([^\"]+)\"").matcher(line);
                Matcher response = Pattern.compile("\"response\":\"([^\"]+)\"").matcher(line);
                if (key.find() && response.find()) {
                    cacheEntries.put(key.group(1),
                            response.group(1).replace("\\\"", "\"").replace("\\n", "\n"));
                }
            }
        }
        return cacheEntries;
    }

    private static String toFindingJson(SemanticFindingArtifact finding) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("kind", "SEMANTIC_FINDING");
            payload.put("promptKey", finding.promptKey());
            payload.put("modelName", finding.modelName());
            payload.put("sourceFile", finding.sourceFile());
            payload.put("declaringType", finding.declaringType());
            payload.put("methodName", finding.methodName());
            payload.put("line", finding.line());
            payload.put("triageReason", finding.triageReason());
            payload.put("status", finding.status());
            payload.put("response", finding.responseJson());
            payload.put("timestamp", finding.timestamp());
            return OBJECT_MAPPER.writeValueAsString(payload);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Unable to serialize semantic finding", exception);
        }
    }

    private record TriageResult(List<SemanticCandidateArtifact> candidates,
                                long excluded) {
    }
}

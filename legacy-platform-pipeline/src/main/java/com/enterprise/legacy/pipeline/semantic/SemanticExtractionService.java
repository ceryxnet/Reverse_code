package com.enterprise.legacy.pipeline.semantic;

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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;

public final class SemanticExtractionService {
    private final SemanticExtractionConfig config;
    private final HttpClient httpClient;
    private int consecutiveFailures;
    private Instant circuitOpenUntil = Instant.EPOCH;

    public SemanticExtractionService(SemanticExtractionConfig config) {
        this.config = config;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(config.timeout())
                .build();
    }

    public SemanticExtractionSummary extract(Path sourceRoot, Path outputDirectory) throws IOException {
        Files.createDirectories(outputDirectory);
        Path cache = outputDirectory.resolve("semantic-response-cache.jsonl");
        Path findings = outputDirectory.resolve("semantic-findings.jsonl");
        Map<String, String> cacheIndex = readCache(cache);

        TriageResult triage = triage(sourceRoot);
        List<SemanticCandidate> candidates = triage.candidates();
        List<SemanticFinding> extracted = new ArrayList<>();
        Totals totals = new Totals();
        totals.excludedBoilerplate = triage.excluded();

        try (BufferedWriter findingWriter = Files.newBufferedWriter(findings, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
             BufferedWriter cacheWriter = Files.newBufferedWriter(cache, StandardCharsets.UTF_8,
                     StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            for (SemanticCandidate candidate : candidates) {
                String prompt = buildPrompt(candidate);
                if (prompt.length() > config.maxPayloadCharacters()) {
                    prompt = prompt.substring(0, config.maxPayloadCharacters());
                }
                totals.payloadBytes += prompt.getBytes(StandardCharsets.UTF_8).length;
                String promptKey = sha256(prompt + "\n" + config.model());
                String cached = cacheIndex.get(promptKey);
                String response;
                if (cached != null) {
                    totals.cacheHits++;
                    response = cached;
                } else {
                    if (Instant.now().isBefore(circuitOpenUntil)) {
                        totals.circuitBreakerOpen++;
                        continue;
                    }
                    totals.inferenceCalls++;
                    try {
                        response = callNode(prompt);
                        consecutiveFailures = 0;
                    } catch (Exception exception) {
                        consecutiveFailures++;
                        totals.failures++;
                        if (consecutiveFailures >= config.circuitFailureThreshold()) {
                            circuitOpenUntil = Instant.now().plus(config.circuitOpenDuration());
                        }
                        response = "";
                    }
                    if (!response.isBlank()) {
                        cacheIndex.put(promptKey, response);
                        cacheWriter.write(toCacheJson(promptKey, config.model(), response));
                        cacheWriter.newLine();
                    }
                }
                SemanticFinding finding = new SemanticFinding(
                        promptKey, config.model(), candidate.sourceFile(),
                        candidate.declaringType(), candidate.methodName(), candidate.line(),
                        response.isBlank() ? "FAILED" : "SUCCEEDED",
                        response, Instant.now().toString());
                extracted.add(finding);
                findingWriter.write(toFindingJson(finding));
                findingWriter.newLine();
            }
        }

        totals.candidates = candidates.size();
        return new SemanticExtractionSummary(totals.candidates, totals.excludedBoilerplate,
                totals.cacheHits, totals.inferenceCalls, totals.failures,
                totals.circuitBreakerOpen, totals.payloadBytes);
    }

    private TriageResult triage(Path sourceRoot) throws IOException {
        List<SemanticCandidate> candidates = new ArrayList<>();
        long excluded = 0;
        if (!Files.isDirectory(sourceRoot)) {
            throw new IllegalArgumentException("Source root is not a directory: " + sourceRoot);
        }
        try (var walk = Files.walk(sourceRoot)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".java"))
                    .filter(path -> !isExcluded(sourceRoot, path));
            for (Path path : (Iterable<Path>) files::iterator) {
                CompilationUnit unit = StaticJavaParser.parse(path);
                String relative = sourceRoot.relativize(path).toString().replace('\\', '/');
                for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
                    String declaringType = type.getFullyQualifiedName().orElse(type.getNameAsString());
                    for (MethodDeclaration method : type.getMethods()) {
                        String name = method.getNameAsString();
                        long complexity = estimateMethodComplexity(method);
                        String source = method.toString();
                        boolean dbAccess = source.matches("(?is).*\\b(Statement|PreparedStatement|CallableStatement|executeQuery|executeUpdate|execute|SELECT|INSERT|UPDATE|DELETE|CALL|MERGE)\\b.*");
                        boolean boilerplate = isBoilerplate(name);
                        boolean dtoOnly = declaringType.toLowerCase(Locale.ROOT).contains("dto")
                                || declaringType.toLowerCase(Locale.ROOT).endsWith("bean");
                        boolean loggingOnly = source.matches("(?is)\\s*.*(LOG|LOGGER|log\\.)(debug|info|warn|error|trace).*");
                        if (boilerplate || dtoOnly || loggingOnly) {
                            excluded++;
                            continue;
                        }
                        if (complexity <= 2 && !dbAccess
                                && method.getAnnotations().isEmpty()) {
                            excluded++;
                            continue;
                        }
                        String reason = dbAccess ? "DB_ACCESS"
                                : complexity > 2 ? "COMPLEXITY" : "ANNOTATED_BUSINESS";
                        candidates.add(new SemanticCandidate(
                                relative,
                                declaringType,
                                name,
                                method.getDeclarationAsString(false, false, true),
                                method.getBegin().map(position -> position.line).orElse(0),
                                complexity,
                                method.getAnnotations().stream()
                                        .map(annotation -> annotation.getNameAsString()).toList(),
                                boundExcerpt(source),
                                reason));
                    }
                }
            }
        }
        return new TriageResult(candidates, excluded);
    }

    private static boolean isBoilerplate(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("get")
                || lower.startsWith("set")
                || lower.startsWith("is")
                || lower.equals("toString")
                || lower.equals("hashCode")
                || lower.equals("equals");
    }

    private static long estimateMethodComplexity(MethodDeclaration method) {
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

    private static String boundExcerpt(String source) {
        return source.length() <= 6000 ? source : source.substring(0, 6000);
    }

    private String buildPrompt(SemanticCandidate candidate) {
        return "Extract only evidence-grounded business rules, calculations, validations, "
                + "authorization constraints, and domain outcomes. "
                + "Do not invent Java/DB2 technology concepts. "
                + "Return JSON with fields: rules, formulas, validations, constraints, citations. "
                + "Cite sourceFile, declaringType, methodName, and line. "
                + "SOURCE_FILE=" + candidate.sourceFile()
                + " DECLARING_TYPE=" + candidate.declaringType()
                + " METHOD=" + candidate.signature()
                + " LINE=" + candidate.line()
                + " TRIAGE=" + candidate.triageReason()
                + "\nSOURCE:\n" + candidate.excerpt();
    }

    private String callNode(String prompt) throws IOException, InterruptedException {
        int attempt = 0;
        while (true) {
            attempt++;
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            trimTrailingSlash(config.aiNodeUrl()) + "/api/generate"))
                    .timeout(config.timeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"model\":\"" + escape(config.model())
                                    + "\",\"prompt\":\"" + escape(prompt)
                                    + "\",\"stream\":false}",
                            StandardCharsets.UTF_8))
                    .build();
            try {
                HttpResponse<String> response =
                        httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    return extractResponseText(response.body());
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

    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String extractResponseText(String body) {
        Matcher response = java.util.regex.Pattern.compile("\"response\":\"(.*?)\"")
                .matcher(body);
        if (response.find()) return unescapeJson(response.group(1));
        return body;
    }

    private Map<String, String> readCache(Path cache) throws IOException {
        Map<String, String> index = new LinkedHashMap<>();
        if (!Files.exists(cache)) return index;
        try (BufferedReader reader = Files.newBufferedReader(cache, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher key = java.util.regex.Pattern.compile("\"promptKey\":\"(.*?)\"").matcher(line);
                Matcher value = java.util.regex.Pattern.compile("\"response\":\"(.*?)\"").matcher(line);
                if (key.find() && value.find()) {
                    index.put(key.group(1), unescapeJson(value.group(1)));
                }
            }
        }
        return index;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte valueByte : digest) {
                result.append(Character.forDigit((valueByte >>> 4) & 0xf, 16));
                result.append(Character.forDigit(valueByte & 0xf, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static String toCacheJson(String promptKey, String model, String response) {
        return "{\"promptKey\":\"" + escape(promptKey)
                + "\",\"model\":\"" + escape(model)
                + "\",\"response\":\"" + escape(response)
                + "\",\"status\":\"SUCCEEDED\",\"timestamp\":\""
                + escape(Instant.now().toString()) + "\"}";
    }

    private static String toFindingJson(SemanticFinding finding) {
        return "{\"promptKey\":\"" + escape(finding.promptKey())
                + "\",\"model\":\"" + escape(finding.model())
                + "\",\"sourceFile\":\"" + escape(finding.sourceFile())
                + "\",\"declaringType\":\"" + escape(finding.declaringType())
                + "\",\"methodName\":\"" + escape(finding.methodName())
                + "\",\"line\":" + finding.line()
                + ",\"status\":\"" + escape(finding.status())
                + "\",\"response\":\"" + escape(finding.response())
                + "\",\"timestamp\":\"" + escape(finding.timestamp()) + "\"}";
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

    private static String unescapeJson(String value) {
        return value.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\");
    }

    private static final class Totals {
        long candidates;
        long excludedBoilerplate;
        long cacheHits;
        long inferenceCalls;
        long failures;
        long circuitBreakerOpen;
        long payloadBytes;
    }

    private record TriageResult(List<SemanticCandidate> candidates, long excluded) {
    }
}

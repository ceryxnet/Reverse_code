package com.enterprise.discovery.api.rag;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@RestController
@RequestMapping("/api/semantic-results")
public class SemanticResultsController {
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() { };

    private final Path inputDirectory;
    private final ObjectMapper objectMapper;

    public SemanticResultsController(
            @Value("${discovery.rag.input-directory:./rag-output}") String inputDirectory,
            ObjectMapper objectMapper) {
        this.inputDirectory = Path.of(inputDirectory).toAbsolutePath().normalize();
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public Map<String, Object> results(
            @RequestParam(defaultValue = "") String repository,
            @RequestParam(defaultValue = "") String domain,
            @RequestParam(defaultValue = "") String module,
            @RequestParam(defaultValue = "") String packagePrefix,
            @RequestParam(defaultValue = "") String triageReason,
            @RequestParam(defaultValue = "") String sourceFile,
            @RequestParam(defaultValue = "") String methodName,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit) throws IOException {
        int boundedOffset = Math.max(0, offset);
        int boundedLimit = Math.max(1, Math.min(limit, 500));
        List<Map<String, Object>> matches = new ArrayList<>();
        Map<String, Long> scopes = new LinkedHashMap<>();
        Set<String> domains = new TreeSet<>();
        Set<String> modules = new TreeSet<>();
        long malformedLines = 0;
        Path semanticDirectory = resolveSemanticDirectory(repository);
        if (Files.isDirectory(semanticDirectory)) {
            try (var paths = Files.walk(semanticDirectory)) {
                for (Path path : (Iterable<Path>) paths.filter(file ->
                                Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                        .filter(file -> {
                            String name = file.getFileName().toString();
                            return name.startsWith("semantic-findings")
                                    && name.endsWith(".jsonl");
                        })::iterator) {
                    String scope = path.getFileName().toString();
                    try (BufferedReader reader =
                                 Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.isBlank()) continue;
                            Map<String, Object> finding;
                            try {
                                finding = objectMapper.readValue(line, MAP_TYPE);
                            } catch (IOException exception) {
                                malformedLines++;
                                continue;
                            }
                            enrich(finding, scope);
                            scopes.merge(scope, 1L, Long::sum);
                            String domainValue = String.valueOf(finding.get("domain"));
                            String moduleValue = String.valueOf(finding.get("module"));
                            if (!domainValue.isBlank()) domains.add(domainValue);
                            if (!moduleValue.isBlank()) modules.add(moduleValue);
                            if (matches(finding, domain, module, packagePrefix,
                                    triageReason, sourceFile, methodName,
                                    status, q)) {
                                matches.add(finding);
                            }
                        }
                    }
                }
            }
        }
        matches.sort(Comparator
                .comparing((Map<String, Object> finding) ->
                        String.valueOf(finding.get("timestamp")),
                        Comparator.reverseOrder())
                .thenComparing(finding ->
                        String.valueOf(finding.get("sourceFile"))));
        int end = (int) Math.min(matches.size(), (long) boundedOffset + boundedLimit);
        List<Map<String, Object>> page = boundedOffset >= matches.size()
                ? List.of()
                : matches.subList(boundedOffset, end);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("total", matches.size());
        response.put("offset", boundedOffset);
        response.put("limit", boundedLimit);
        response.put("items", page);
        response.put("scopes", scopes);
        response.put("malformedLines", malformedLines);
        response.put("domains", domains);
        response.put("modules", modules);
        return response;
    }

    private Path resolveSemanticDirectory(String repository) throws IOException {
        if (repository.isBlank()) return inputDirectory.resolve("semantic");
        Path name = Path.of(repository);
        if (name.isAbsolute() || name.getNameCount() != 1
                || ".".equals(repository) || "..".equals(repository)
                || repository.contains("\\") || repository.contains("/")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Repository must be a first-level directory name");
        }
        Path directory = inputDirectory.resolve(repository + "_DISCOVER").resolve("semantic");
        if (Files.exists(directory) && Files.exists(inputDirectory)
                && !directory.toRealPath().startsWith(inputDirectory.toRealPath())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Semantic output escapes output directory");
        }
        return directory;
    }

    private static void enrich(Map<String, Object> finding, String scope) {
        String source = String.valueOf(finding.getOrDefault("sourceFile", ""));
        String type = String.valueOf(finding.getOrDefault("declaringType", ""));
        String[] segments = source.split("/");
        finding.put("domain", segments.length == 0 ? "root" : segments[0]);
        finding.put("module", segments.length < 3
                ? source
                : String.join("/", List.of(segments[0], segments[1], segments[2])));
        int separator = type.lastIndexOf('.');
        finding.put("packageName", separator < 0 ? "" : type.substring(0, separator));
        finding.put("scope", scope);
        String response = String.valueOf(finding.getOrDefault("response", ""));
        finding.put("response", response);
        finding.putIfAbsent("triageReason", inferTriageReason(response));
    }

    private static boolean matches(
            Map<String, Object> finding, String domain, String module,
            String packagePrefix, String triageReason, String sourceFile,
            String methodName, String status, String query) {
        if (!containsIgnoreCase(finding.get("domain"), domain)) return false;
        if (!containsIgnoreCase(finding.get("module"), module)) return false;
        if (!startsWithIgnoreCase(finding.get("packageName"), packagePrefix)) return false;
        if (!containsIgnoreCase(finding.get("triageReason"), triageReason)) return false;
        if (!containsIgnoreCase(finding.get("sourceFile"), sourceFile)) return false;
        if (!containsIgnoreCase(finding.get("methodName"), methodName)) return false;
        if (!containsIgnoreCase(finding.get("status"), status)) return false;
        if (query.isBlank()) return true;
        String haystack = (String.valueOf(finding.get("declaringType")) + " "
                + finding.get("methodName") + " " + finding.get("sourceFile")
                + " " + finding.get("response"))
                .toLowerCase(Locale.ROOT);
        return haystack.contains(query.toLowerCase(Locale.ROOT));
    }

    private static boolean containsIgnoreCase(Object actual, String expected) {
        return expected.isBlank()
                || String.valueOf(actual).toLowerCase(Locale.ROOT)
                .contains(expected.toLowerCase(Locale.ROOT));
    }

    private static boolean startsWithIgnoreCase(Object actual, String expected) {
        return expected.isBlank()
                || String.valueOf(actual).toLowerCase(Locale.ROOT)
                .startsWith(expected.toLowerCase(Locale.ROOT));
    }

    private static String inferTriageReason(String response) {
        String lower = response.toLowerCase(Locale.ROOT);
        if (lower.contains("sql") || lower.contains("jdbc")) return "DB_ACCESS";
        if (lower.contains("cache") || lower.contains("annotation")) {
            return "ANNOTATED_BUSINESS";
        }
        return "AI_RESULT";
    }
}

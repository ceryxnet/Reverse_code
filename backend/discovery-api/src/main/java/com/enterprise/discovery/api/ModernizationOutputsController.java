package com.enterprise.discovery.api;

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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/modernization-outputs")
public class ModernizationOutputsController {
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() { };
    private static final int MAX_DOCUMENT_BYTES = 5 * 1024 * 1024;

    private final Path outputRoot;
    private final ObjectMapper objectMapper;

    public ModernizationOutputsController(
            @Value("${discovery.rag.input-directory:./rag-output}") String outputRoot,
            ObjectMapper objectMapper) {
        this.outputRoot = Path.of(outputRoot).toAbsolutePath().normalize();
        this.objectMapper = objectMapper;
    }

    @GetMapping("/ddd")
    public Map<String, Object> ddd(
            @RequestParam(defaultValue = "") String repository,
            @RequestParam(defaultValue = "") String domain,
            @RequestParam(defaultValue = "") String kind,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit) throws IOException {
        Path path = repositoryRoot(repository)
                .resolve("modernization/ddd-modernization.jsonl");
        List<Map<String, Object>> all = readJsonl(path);
        List<Map<String, Object>> matches = all.stream()
                .filter(item -> contains(item.get("boundedContext"), domain))
                .filter(item -> contains(item.get("dddKind"), kind))
                .filter(item -> matchesQuery(item, q))
                .sorted(Comparator
                        .comparing((Map<String, Object> item) ->
                                String.valueOf(item.getOrDefault("boundedContext", "")))
                        .thenComparing(item ->
                                String.valueOf(item.getOrDefault("name", ""))))
                .toList();
        int boundedOffset = Math.max(0, offset);
        int boundedLimit = Math.max(1, Math.min(limit, 500));
        int end = Math.min(matches.size(), boundedOffset + boundedLimit);
        List<Map<String, Object>> items = boundedOffset >= matches.size()
                ? List.of() : matches.subList(boundedOffset, end);

        Map<String, Long> kinds = countBy(all, "dddKind");
        Map<String, Long> domains = countBy(all, "boundedContext");
        Map<String, Long> evidenceByDomain = new LinkedHashMap<>();
        for (Map<String, Object> item : all) {
            String context = String.valueOf(item.getOrDefault(
                    "boundedContext", "Unassigned"));
            evidenceByDomain.merge(context,
                    (long) list(item, "evidenceRefs").size(), Long::sum);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", matches.size());
        result.put("offset", boundedOffset);
        result.put("limit", boundedLimit);
        result.put("items", items);
        result.put("domains", domains);
        result.put("kinds", kinds);
        result.put("evidenceByDomain", evidenceByDomain);
        result.put("contracts", List.of("openapi.yaml", "asyncapi.yaml"));
        return result;
    }

    @GetMapping("/documentation")
    public Map<String, Object> documentation(
            @RequestParam(defaultValue = "") String repository,
            @RequestParam(defaultValue = "") String category,
            @RequestParam(defaultValue = "") String q) throws IOException {
        Path root = repositoryRoot(repository)
                .resolve("generated-documentation").normalize();
        List<Map<String, Object>> documents = new ArrayList<>();
        if (Files.isDirectory(root)) {
            try (var paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    String documentCategory = categoryFor(relative);
                    if (!category.isBlank()
                            && !documentCategory.equalsIgnoreCase(category)) continue;
                    if (!q.isBlank() && !relative.toLowerCase(Locale.ROOT)
                            .contains(q.toLowerCase(Locale.ROOT))) continue;
                    Map<String, Object> document = new LinkedHashMap<>();
                    document.put("path", relative);
                    document.put("name", path.getFileName().toString());
                    document.put("category", documentCategory);
                    document.put("format", formatFor(relative));
                    document.put("sizeBytes", Files.size(path));
                    documents.add(document);
                }
            }
        }
        documents.sort(Comparator.comparing(item ->
                String.valueOf(item.get("path"))));
        Map<String, Long> categories = countBy(documents, "category");
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("total", documents.size());
        response.put("items", documents);
        response.put("categories", categories);
        return response;
    }

    @GetMapping("/documentation/content")
    public Map<String, Object> documentationContent(
            @RequestParam(defaultValue = "") String repository,
            @RequestParam String path) throws IOException {
        Path root = repositoryRoot(repository).resolve("generated-documentation")
                .toAbsolutePath().normalize();
        Path file = root.resolve(path).normalize();
        if (!file.startsWith(root) || path.startsWith("/")) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Documentation path is invalid");
        }
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Documentation file not found");
        }
        if (Files.size(file) > MAX_DOCUMENT_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Documentation preview is limited to 5 MiB");
        }
        String content = Files.readString(file, StandardCharsets.UTF_8);
        return Map.of(
                "path", path,
                "content", content,
                "format", formatFor(path),
                "category", categoryFor(path));
    }

    private Path repositoryRoot(String repository) {
        if (repository.isBlank()) return outputRoot;
        Path name = Path.of(repository);
        if (name.isAbsolute() || name.getNameCount() != 1
                || ".".equals(repository) || "..".equals(repository)) {
            return outputRoot.resolve("__invalid_repository__");
        }
        return outputRoot.resolve(repository + "_DISCOVER").normalize();
    }

    private List<Map<String, Object>> readJsonl(Path path) throws IOException {
        if (!Files.isRegularFile(path)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        try (BufferedReader reader =
                     Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                try {
                    result.add(objectMapper.readValue(line, MAP_TYPE));
                } catch (IOException ignored) {
                    // Preserve valid rows if one historical artifact line is malformed.
                }
            }
        }
        return result;
    }

    private static Map<String, Long> countBy(
            List<Map<String, Object>> items, String field) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Map<String, Object> item : items) {
            String key = String.valueOf(item.getOrDefault(field, "Other"));
            if (key.isBlank()) key = "Unassigned";
            result.merge(key, 1L, Long::sum);
        }
        return result;
    }

    private static List<String> list(Map<String, Object> item, String name) {
        Object value = item.get(name);
        if (!(value instanceof List<?> values)) return List.of();
        return values.stream().map(String::valueOf)
                .filter(entry -> !entry.isBlank()).toList();
    }

    private static boolean contains(Object value, String search) {
        return search.isBlank() || String.valueOf(value).toLowerCase(Locale.ROOT)
                .contains(search.toLowerCase(Locale.ROOT));
    }

    private static boolean matchesQuery(Map<String, Object> item, String query) {
        if (query.isBlank()) return true;
        String lower = query.toLowerCase(Locale.ROOT);
        return String.valueOf(item.get("name")).toLowerCase(Locale.ROOT).contains(lower)
                || String.valueOf(item.get("description")).toLowerCase(Locale.ROOT)
                .contains(lower)
                || String.valueOf(item.get("evidenceRefs")).toLowerCase(Locale.ROOT)
                .contains(lower);
    }

    private static String categoryFor(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.startsWith("diagrams/")) return "Diagrams";
        if (lower.endsWith(".md")) return "Documentation";
        if (lower.endsWith(".adoc")) return "Architecture";
        if (lower.endsWith(".html")) return "Site";
        if (lower.contains("openapi") || lower.contains("asyncapi")) return "API Contracts";
        return "Other";
    }

    private static String formatFor(String path) {
        String file = path.toLowerCase(Locale.ROOT);
        int dot = file.lastIndexOf('.');
        return dot < 0 ? "file" : file.substring(dot + 1);
    }
}

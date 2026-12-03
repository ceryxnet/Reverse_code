package com.enterprise.discovery.api.rag;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@RestController
@RequestMapping("/api/e2e-flows")
public class E2eFlowController {
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() { };

    private final Path inputDirectory;
    private final ObjectMapper objectMapper;

    public E2eFlowController(
            @Value("${discovery.rag.input-directory:./rag-output}") String inputDirectory,
            ObjectMapper objectMapper) {
        this.inputDirectory = Path.of(inputDirectory);
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public Map<String, Object> flows(
            @RequestParam(defaultValue = "") String repository,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "") String action,
            @RequestParam(defaultValue = "") String service,
            @RequestParam(defaultValue = "") String table,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "") String objectFunction,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit) throws IOException {
        int boundedOffset = Math.max(0, offset);
        int boundedLimit = Math.max(1, Math.min(limit, 200));
        List<Map<String, Object>> matches = new ArrayList<>();
        Set<String> actions = new TreeSet<>();
        Set<String> services = new TreeSet<>();
        Set<String> tables = new TreeSet<>();
        Set<String> objectFunctions = new TreeSet<>();
        long resolved = 0;
        long unresolved = 0;

        Path selectedDirectory = resolveRepositoryDirectory(repository);
        for (Path path : List.of(
                selectedDirectory.resolve("enterprise-e2e-output.jsonl"),
                selectedDirectory.resolve("object-function-flow-output.jsonl"))) {
            if (!Files.isRegularFile(path)) continue;
            try (BufferedReader reader =
                         Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) continue;
                    Map<String, Object> flow;
                    try {
                        flow = objectMapper.readValue(line, MAP_TYPE);
                    } catch (IOException ignored) {
                        continue;
                    }
                    String actionValue = firstNonBlank(
                            text(flow, "strutsAction"), text(flow, "entryName"),
                            text(flow, "entryClass"));
                    String serviceValue = firstNonBlank(
                            text(flow, "ejbBean"), text(flow, "springBean"));
                    String tableValue = text(flow, "physicalObject");
                    String objectFunctionValue = text(flow, "objectFunction");
                    boolean isResolved = "OBJECT_FUNCTION_FLOW".equals(text(flow, "kind"))
                            ? "LITERAL".equals(text(flow, "resolutionKind"))
                                    || "XML".equals(text(flow, "resolutionKind"))
                            : list(flow, "unresolvedSteps").isEmpty();
                    if (!actionValue.isBlank()) actions.add(actionValue);
                    if (!serviceValue.isBlank()) services.add(serviceValue);
                    if (!tableValue.isBlank()) tables.add(tableValue);
                    if (!objectFunctionValue.isBlank()
                            && !"UNRESOLVED".equals(objectFunctionValue)) {
                        objectFunctions.add(objectFunctionValue);
                    }
                    if (isResolved) resolved++;
                    else unresolved++;
                    if (matches(flow, q, action, service, table, status,
                            objectFunction)) {
                        matches.add(flow);
                    }
                }
            }
        }

        int end = Math.min(matches.size(), boundedOffset + boundedLimit);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", matches.size());
        result.put("offset", boundedOffset);
        result.put("limit", boundedLimit);
        result.put("items", boundedOffset >= matches.size()
                ? List.of() : matches.subList(boundedOffset, end));
        result.put("actions", actions);
        result.put("services", services);
        result.put("tables", tables);
        result.put("objectFunctions", objectFunctions);
        result.put("resolved", resolved);
        result.put("unresolved", unresolved);
        return result;
    }

    private static boolean matches(
            Map<String, Object> flow, String query, String action,
            String service, String table, String status, String objectFunction) {
        String actionValue = firstNonBlank(
                text(flow, "strutsAction"), text(flow, "entryName"),
                text(flow, "entryClass"));
        String serviceValue = firstNonBlank(
                text(flow, "ejbBean"), text(flow, "springBean"));
        String tableValue = text(flow, "physicalObject");
        boolean resolved = "OBJECT_FUNCTION_FLOW".equals(text(flow, "kind"))
                ? "LITERAL".equals(text(flow, "resolutionKind"))
                        || "XML".equals(text(flow, "resolutionKind"))
                : list(flow, "unresolvedSteps").isEmpty();
        if (!action.isBlank() && !actionValue.equals(action)) return false;
        if (!service.isBlank() && !serviceValue.equals(service)) return false;
        if (!table.isBlank() && !tableValue.equals(table)) return false;
        if (!objectFunction.isBlank()
                && !text(flow, "objectFunction").equals(objectFunction)) return false;
        if ("resolved".equalsIgnoreCase(status) && !resolved) return false;
        if ("unresolved".equalsIgnoreCase(status) && resolved) return false;
        if (query.isBlank()) return true;
        String haystack = (actionValue + " " + serviceValue + " "
                + tableValue + " " + text(flow, "actionType") + " "
                + text(flow, "daoMethod")).toLowerCase(Locale.ROOT);
        haystack += " " + text(flow, "objectFunction").toLowerCase(Locale.ROOT)
                + " " + text(flow, "entryClass").toLowerCase(Locale.ROOT);
        return haystack.contains(query.toLowerCase(Locale.ROOT));
    }

    private Path resolveRepositoryDirectory(String repository) {
        if (repository.isBlank()) return inputDirectory;
        Path name = Path.of(repository);
        if (name.isAbsolute() || name.getNameCount() != 1
                || ".".equals(repository) || "..".equals(repository)) {
            throw new IllegalArgumentException(
                    "Repository must be a mounted first-level directory name");
        }
        return inputDirectory.resolve(repository + "_DISCOVER").normalize();
    }

    private static String text(Map<String, Object> flow, String name) {
        Object value = flow.get(name);
        return value == null ? "" : String.valueOf(value);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (!value.isBlank()) return value;
        return "";
    }

    private static List<String> list(Map<String, Object> flow, String name) {
        Object value = flow.get(name);
        if (!(value instanceof List<?> values)) return List.of();
        return values.stream().map(String::valueOf).filter(item -> !item.isBlank())
                .toList();
    }
}

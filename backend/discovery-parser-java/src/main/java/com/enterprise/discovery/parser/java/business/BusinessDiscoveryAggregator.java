package com.enterprise.discovery.parser.java.business;

import com.enterprise.discovery.common.checkpoint.Sha256;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BusinessDiscoveryAggregator {
    public BusinessDiscoverySummary aggregate(Path inputDirectory,
                                              Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        List<String> semantic = readJsonl(inputDirectory,
                "SEMANTIC_FINDING", "semantic-findings");
        List<String> flows = readJsonl(inputDirectory,
                "E2E_FLOW", "e2e");
        Map<String, BusinessConceptArtifact> concepts = new LinkedHashMap<>();
        long failures = 0;

        for (String fact : semantic) {
            String status = field(fact, "status");
            if (!"SUCCEEDED".equals(status)) continue;
            String source = field(fact, "sourceFile");
            String type = field(fact, "declaringType");
            String method = field(fact, "methodName");
            String area = inferArea(type + " " + method);
            addConcept(concepts, "FUNCTIONAL_AREA", area, area,
                    "Functional area evidenced by semantic extraction.",
                    List.of(), List.of(), List.of(source));
            addConcept(concepts, "BUSINESS_CAPABILITY",
                    area + " " + normalize(method),
                    area, "Business capability inferred from source evidence.",
                    List.of(), List.of(), List.of(source));
            String response = field(fact, "response");
            for (String rule : extractRules(response, method)) {
                addConcept(concepts, "BUSINESS_RULE", rule, area,
                        "Evidence-grounded business rule.",
                        List.of("System"), List.of(rule), List.of(source));
            }
        }

        for (String flow : flows) {
            String action = field(flow, "strutsAction");
            String physical = field(flow, "physicalObject");
            String operation = field(flow, "operation");
            String area = inferArea(action + " " + physical);
            List<String> evidence = fieldArray(flow, "sourceRefs");
            addConcept(concepts, "FUNCTIONAL_AREA", area, area,
                    "Functional area inferred from end-to-end flow.",
                    List.of("End User"), List.of(), evidence);
            addConcept(concepts, "BUSINESS_CAPABILITY",
                    area + " Processing", area,
                    "End-to-end business capability.",
                    List.of("End User"), List.of(), evidence);
            addConcept(concepts, "USE_CASE",
                    action.isBlank() ? "Execute Business Flow"
                            : "Execute " + normalize(action),
                    area, "Technology-neutral use case.",
                    List.of("End User"), List.of(), evidence);
            addConcept(concepts, "PROCESS",
                    (operation.isBlank() ? "Process" : normalize(operation))
                            + " " + normalize(action),
                    area, "Business process correlated to source and physical evidence.",
                    List.of("End User", "System"), List.of(), evidence);
        }

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (BusinessConceptArtifact concept : concepts.values()) {
                writer.write(toJson(concept));
                writer.newLine();
            }
        }

        long functionalAreas = concepts.values().stream()
                .filter(concept -> concept.kind().equals("FUNCTIONAL_AREA")).count();
        long capabilities = concepts.values().stream()
                .filter(concept -> concept.kind().equals("BUSINESS_CAPABILITY")).count();
        long useCases = concepts.values().stream()
                .filter(concept -> concept.kind().equals("USE_CASE")).count();
        long processes = concepts.values().stream()
                .filter(concept -> concept.kind().equals("PROCESS")).count();
        long rules = concepts.values().stream()
                .filter(concept -> concept.kind().equals("BUSINESS_RULE")).count();
        long evidenceLinks = concepts.values().stream()
                .mapToLong(concept -> concept.evidenceRefs().size()).sum();
        return new BusinessDiscoverySummary(semantic.size(), flows.size(),
                functionalAreas, capabilities, useCases, processes,
                rules, evidenceLinks, failures);
    }

    private static void addConcept(Map<String, BusinessConceptArtifact> concepts,
                                   String kind, String name, String area,
                                   String description, List<String> actors,
                                   List<String> rules, List<String> evidence) {
        if (name.isBlank()) return;
        String normalized = normalize(name);
        String id = kind + ":" + normalized;
        BusinessConceptArtifact existing = concepts.get(id);
        if (existing == null) {
            concepts.put(id, new BusinessConceptArtifact(
                    id, kind, normalized, normalize(area), description,
                    distinct(actors), distinct(rules), distinct(evidence),
                    Sha256.hash(id)));
        } else {
            concepts.put(id, new BusinessConceptArtifact(existing.conceptId(),
                    existing.kind(), existing.name(), existing.functionalArea(),
                    existing.description(),
                    distinct(concat(existing.actors(), actors)),
                    distinct(concat(existing.rules(), rules)),
                    distinct(concat(existing.evidenceRefs(), evidence)),
                    existing.sha256()));
        }
    }

    private static String inferArea(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("order") || lower.contains("customer")
                || lower.contains("sale")) return "Orders";
        if (lower.contains("payment") || lower.contains("invoice")
                || lower.contains("billing")) return "Payments";
        if (lower.contains("inventory") || lower.contains("stock")) return "Inventory";
        if (lower.contains("employee") || lower.contains("personnel")) return "People";
        if (lower.contains("account")) return "Accounts";
        if (lower.contains("auth") || lower.contains("permission")
                || lower.contains("role")) return "Authorization";
        return "General Business";
    }

    private static List<String> extractRules(String response, String method) {
        List<String> rules = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)(?:rule|constraint|validation|formula)[^,:\\n]*[:\\-]?\\s*([^,.\\n]{3,80})")
                .matcher(response);
        while (matcher.find()) {
            String rule = normalize(matcher.group(1).trim());
            if (!rule.isBlank()) rules.add(rule);
        }
        if (rules.isEmpty() && response.toLowerCase(Locale.ROOT).matches(
                "(.*\\brule\\b.*|.*\\bconstraint\\b.*|.*\\bvalidation\\b.*|.*\\bformula\\b.*)")) {
            rules.add(normalize(method) + " Business Rule");
        }
        return rules;
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String[] parts = value.trim().replaceAll("([a-z])([A-Z])", "$1 $2")
                .replaceAll("[^A-Za-z0-9]+", " ")
                .trim().split("\\s+");
        if (parts.length == 0) return "";
        List<String> normalized = new ArrayList<>();
        for (String part : parts) {
            if (!part.isBlank()) normalized.add(part.substring(0, 1).toUpperCase(Locale.ROOT)
                    + part.substring(1).toLowerCase(Locale.ROOT));
        }
        return String.join(" ", normalized);
    }

    private static List<String> concat(List<String> left, List<String> right) {
        List<String> result = new ArrayList<>(left);
        result.addAll(right);
        return result;
    }

    private static List<String> distinct(List<String> values) {
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) if (!value.isBlank()) result.add(value);
        return List.copyOf(result);
    }

    private List<String> readJsonl(Path input, String kind, String hint) throws IOException {
        List<String> facts = new ArrayList<>();
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                if (!path.getFileName().toString().toLowerCase().contains(hint)
                        && !hint.equals("SEMANTIC_FINDING")) continue;
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains("\"kind\":\"" + kind + "\"")
                                || line.contains(kind)) facts.add(line);
                    }
                }
            }
        }
        return facts;
    }

    private static String field(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"([^\"]*)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static List<String> fieldArray(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(line);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"([^\"]+)\"").matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private static String toJson(BusinessConceptArtifact concept) {
        return "{\"kind\":\"BUSINESS_CONCEPT\",\"conceptId\":\"" + escape(concept.conceptId())
                + "\",\"conceptKind\":\"" + escape(concept.kind())
                + "\",\"name\":\"" + escape(concept.name())
                + "\",\"functionalArea\":\"" + escape(concept.functionalArea())
                + "\",\"description\":\"" + escape(concept.description())
                + "\",\"actors\":" + toArray(concept.actors())
                + ",\"rules\":" + toArray(concept.rules())
                + ",\"evidenceRefs\":" + toArray(concept.evidenceRefs())
                + ",\"sha256\":\"" + escape(concept.sha256()) + "\"}";
    }

    private static String toArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(BusinessDiscoveryAggregator::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}

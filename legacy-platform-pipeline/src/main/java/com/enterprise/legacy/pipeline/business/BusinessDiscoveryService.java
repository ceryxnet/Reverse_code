package com.enterprise.legacy.pipeline.business;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BusinessDiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".business-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".business-catalog.jsonl";

    public BusinessDiscoverySummary discover(Path inputDirectory, Path outputDirectory) throws IOException {
        Path input = inputDirectory.toAbsolutePath().normalize();
        if (!Files.isDirectory(input)) {
            throw new IllegalArgumentException("Input directory is not a directory: " + input);
        }
        Files.createDirectories(outputDirectory);

        String inputKey = hashInput(input);
        Path checkpoint = outputDirectory.resolve(input.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(input.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        if (inputKey.equals(prior.get("input")) && Files.exists(jsonl)) {
            writeCheckpoint(checkpoint, Map.of("input", inputKey));
            return summarizeExisting(input, jsonl, 1);
        }

        List<String> semantic = readFacts(input, "semantic-findings.jsonl");
        List<String> flows = readFacts(input, ".e2e-flows.jsonl");
        List<BusinessConceptFact> concepts = aggregate(semantic, flows);
        Totals totals = countConcepts(concepts);
        totals.semanticFacts = semantic.size();
        totals.flowFacts = flows.size();

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (BusinessConceptFact concept : concepts) {
                writer.write("{\"kind\":\"BUSINESS_CONCEPT\"," + toJson(concept) + "}");
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, Map.of("input", inputKey));
        return new BusinessDiscoverySummary(totals.semanticFacts, totals.flowFacts,
                totals.functionalAreas, totals.capabilities, totals.useCases,
                totals.processes, totals.rules, totals.evidenceLinks,
                0, 0);
    }

    private List<BusinessConceptFact> aggregate(List<String> semantic, List<String> flows) {
        Map<String, BusinessConceptFact> concepts = new LinkedHashMap<>();

        for (String finding : semantic) {
            if (!"SUCCEEDED".equals(field(finding, "status"))) continue;
            String source = field(finding, "sourceFile");
            String type = field(finding, "declaringType");
            String method = field(finding, "methodName");
            String area = inferArea(type, method, field(finding, "response"));
            String capabilityName = inferCapability(area, method);
            addConcept(concepts, "FUNCTIONAL_AREA", area, area,
                    "Functional area evidenced by legacy operations.",
                    List.of(), List.of(), List.of(source));
            addConcept(concepts, "BUSINESS_CAPABILITY", capabilityName, area,
                    "Capability extracted from business-oriented source evidence.",
                    List.of(), List.of(), List.of(source));

            List<String> rules = extractRuleNames(field(finding, "response"), method);
            for (String rule : rules) {
                addConcept(concepts, "BUSINESS_RULE", rule, area,
                        "Evidence-grounded business rule.",
                        List.of("System"), List.of(rule), List.of(source));
            }
        }

        for (String flow : flows) {
            if (!flow.contains("\"kind\":\"E2E_FLOW\"")) continue;
            String action = field(flow, "strutsAction");
            String bean = field(flow, "springBean");
            String ejb = field(flow, "ejbBean");
            String physical = field(flow, "physicalObject");
            String operation = field(flow, "operation");
            String area = inferArea(bean + " " + ejb + " " + physical,
                    action, operation);
            String capability = inferCapability(area, action);
            String useCaseName = useCaseName(action, capability);
            String processName = processName(action, operation);
            List<String> evidence = fieldArray(flow, "sourceRefs");

            addConcept(concepts, "FUNCTIONAL_AREA", area, area,
                    "Functional area assembled from enterprise vertical flow.",
                    inferActors(action), List.of(), evidence);
            addConcept(concepts, "BUSINESS_CAPABILITY", capability, area,
                    "End-to-end business capability.",
                    inferActors(action), List.of(), evidence);
            addConcept(concepts, "USE_CASE", useCaseName, area,
                    "User-visible use case traced through the legacy flow.",
                    inferActors(action), List.of(), evidence);
            addConcept(concepts, "PROCESS", processName, area,
                    "Business process correlation with operation and physical evidence.",
                    inferActors(action), List.of(), evidence);
        }
        return List.copyOf(concepts.values());
    }

    private static void addConcept(Map<String, BusinessConceptFact> concepts,
                                   String kind, String name, String area,
                                   String description, List<String> actors,
                                   List<String> rules, List<String> evidence) {
        if (name.isBlank()) return;
        String normalized = normalizeName(name);
        String id = kind + ":" + normalized;
        BusinessConceptFact existing = concepts.get(id);
        if (existing == null) {
            concepts.put(id, new BusinessConceptFact(id, kind, normalized,
                    normalizeName(area), description,
                    distinct(actors), distinct(rules), distinct(evidence)));
        } else {
            concepts.put(id, new BusinessConceptFact(existing.id(), existing.kind(),
                    existing.name(), existing.area(), existing.description(),
                    distinct(concat(existing.actors(), actors)),
                    distinct(concat(existing.rules(), rules)),
                    distinct(concat(existing.evidence(), evidence))));
        }
    }

    private static String inferArea(String type, String method, String response) {
        String normalized = (type + " " + method + " " + response).toLowerCase(Locale.ROOT);
        if (normalized.contains("order") || normalized.contains("customer")
                || normalized.contains("sale")) return "Orders";
        if (normalized.contains("payment") || normalized.contains("invoice")
                || normalized.contains("billing")) return "Payments";
        if (normalized.contains("account") || normalized.contains("customer")) return "Accounts";
        if (normalized.contains("employee") || normalized.contains("personnel")) return "People";
        if (normalized.contains("inventory") || normalized.contains("stock")) return "Inventory";
        if (normalized.contains("auth") || normalized.contains("permission")
                || normalized.contains("role")) return "Authorization";
        return "General Business";
    }

    private static String inferCapability(String area, String method) {
        String action = normalizeName(method);
        if (action.isBlank()) action = "Process";
        return area + " " + action;
    }

    private static String useCaseName(String action, String capability) {
        if (!action.isBlank()) return "Execute " + normalizeName(action);
        return "Use " + capability;
    }

    private static String processName(String action, String operation) {
        String operationName = operation.isBlank() ? "Process" : normalizeName(operation);
        String actionName = action.isBlank() ? "Business Flow" : normalizeName(action);
        return operationName + " " + actionName;
    }

    private static List<String> inferActors(String action) {
        if (!action.isBlank()) return List.of("End User", "Application");
        return List.of("System");
    }

    private static List<String> extractRuleNames(String response, String method) {
        List<String> rules = new ArrayList<>();
        if (response.isBlank()) return rules;
        Matcher named = Pattern.compile(
                "(?i)(?:rule|constraint|validation|formula)[^,:\\n]*[:\\-]?\\s*([^,\\.\\n]{3,80})")
                .matcher(response);
        while (named.find()) {
            String rule = normalizeName(named.group(1).trim());
            if (!rule.isBlank()) rules.add(rule);
        }
        if (rules.isEmpty() && !response.matches("(?is).*\\{\\s*\\\"rules\\\"\\s*:\\s*\\[\\]\\s*\\}.*")
                && response.toLowerCase(Locale.ROOT).matches(
                "(.*\\brule\\b.*|.*\\bconstraint\\b.*|.*\\bvalidat.*|.*\\bformula.*)")) {
            rules.add(normalizeName(method) + " business rule");
        }
        return rules;
    }

    private static String normalizeName(String value) {
        if (value == null) return "";
        String[] parts = value.trim().replaceAll("([a-z])([A-Z])", "$1 $2")
                .replaceAll("[^A-Za-z0-9]+", " ")
                .trim().split("\\s+");
        if (parts.length == 0) return "";
        List<String> normalized = new ArrayList<>();
        for (String part : parts) {
            if (!part.isBlank()) {
                normalized.add(part.substring(0, 1).toUpperCase(Locale.ROOT)
                        + part.substring(1).toLowerCase(Locale.ROOT));
            }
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

    private Totals countConcepts(List<BusinessConceptFact> concepts) {
        Totals totals = new Totals();
        for (BusinessConceptFact concept : concepts) {
            switch (concept.kind()) {
                case "FUNCTIONAL_AREA" -> totals.functionalAreas++;
                case "BUSINESS_CAPABILITY" -> totals.capabilities++;
                case "USE_CASE" -> totals.useCases++;
                case "PROCESS" -> totals.processes++;
                case "BUSINESS_RULE" -> totals.rules++;
                default -> { }
            }
            totals.evidenceLinks += concept.evidence().size();
        }
        return totals;
    }

    private BusinessDiscoverySummary summarizeExisting(Path input, Path jsonl, long unchanged)
            throws IOException {
        Totals totals = new Totals();
        totals.semanticFacts = countFacts(input, "semantic-findings.jsonl");
        totals.flowFacts = countFacts(input, ".e2e-flows.jsonl");
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("\"kind\":\"BUSINESS_CONCEPT\"")) {
                    String conceptKind = field(line, "kind"); // line kind is BusinessConcept
                    String kind = field(line, "businessKind");
                    if (kind.isBlank()) kind = field(line, "conceptKind");
                    switch (kind) {
                        case "FUNCTIONAL_AREA" -> totals.functionalAreas++;
                        case "BUSINESS_CAPABILITY" -> totals.capabilities++;
                        case "USE_CASE" -> totals.useCases++;
                        case "PROCESS" -> totals.processes++;
                        case "BUSINESS_RULE" -> totals.rules++;
                        default -> { }
                    }
                }
            }
        }
        return new BusinessDiscoverySummary(totals.semanticFacts, totals.flowFacts,
                totals.functionalAreas, totals.capabilities, totals.useCases,
                totals.processes, totals.rules, totals.evidenceLinks,
                unchanged, 0);
    }

    private static long countFacts(Path input, String suffix) throws IOException {
        long count = 0;
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(suffix))::iterator) {
                try (var lines = Files.lines(path, StandardCharsets.UTF_8)) {
                    count += lines.count();
                }
            }
        }
        return count;
    }

    private static List<String> readFacts(Path input, String suffix) throws IOException {
        List<String> result = new ArrayList<>();
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(suffix))::iterator) {
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.isBlank()) result.add(line);
                    }
                }
            }
        }
        return result;
    }

    private String hashInput(Path input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var paths = Files.walk(input)) {
                for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                    if (path.getFileName().toString().endsWith(".jsonl")) {
                        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                            digest.update(line.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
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

    private static String field(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"(.*?)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static List<String> fieldArray(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(line);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"(.*?)\"").matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private static String toJson(BusinessConceptFact concept) {
        return "\"id\":\"" + escape(concept.id())
                + "\",\"businessKind\":\"" + escape(concept.kind())
                + "\",\"name\":\"" + escape(concept.name())
                + "\",\"area\":\"" + escape(concept.area())
                + "\",\"description\":\"" + escape(concept.description())
                + "\",\"actors\":" + toStringArray(concept.actors())
                + ",\"rules\":" + toStringArray(concept.rules())
                + ",\"evidence\":" + toStringArray(concept.evidence()) + "}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(BusinessDiscoveryService::escape).toList()) + "\"]";
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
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

    private static final class Totals {
        long semanticFacts;
        long flowFacts;
        long functionalAreas;
        long capabilities;
        long useCases;
        long processes;
        long rules;
        long evidenceLinks;
    }
}

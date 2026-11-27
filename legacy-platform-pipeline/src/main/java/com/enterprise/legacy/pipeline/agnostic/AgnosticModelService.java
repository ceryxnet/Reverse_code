package com.enterprise.legacy.pipeline.agnostic;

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

public final class AgnosticModelService {
    private static final String CHECKPOINT_SUFFIX = ".agnostic-model-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".technology-agnostic-model.jsonl";
    private static final Set<String> LEAKAGE_TERMS = Set.of(
            "java", "javax", "ejb", "struts", "jndi", "jdbc", "jdbc statement",
            "db2", "syscat", "jpa", "springframework", "hibernate",
            "servlet", "jsp", "preparedstatement", "callablestatement");

    public AgnosticModelSummary build(Path inputDirectory, Path outputDirectory) throws IOException {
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

        List<String> facts = readCatalogFacts(input);
        Map<String, AgnosticConceptFact> concepts = new LinkedHashMap<>();
        Totals totals = new Totals();

        for (String fact : facts) {
            if (!fact.contains("\"kind\":\"BUSINESS_CONCEPT\"")) continue;
            totals.businessFacts++;
            String kind = field(fact, "businessKind");
            String name = stripTechnology(field(fact, "name"));
            String area = stripTechnology(field(fact, "area"));
            List<String> evidenceRefs = fieldArray(fact, "evidence");
            List<String> legacyLinks = inferLegacyLinks(fact);
            if (name.isBlank()) continue;

            String neutralKind = switch (kind) {
                case "FUNCTIONAL_AREA" -> "BUSINESS_SERVICE";
                case "BUSINESS_CAPABILITY" -> "BUSINESS_SERVICE";
                case "USE_CASE" -> "PROCESS";
                case "PROCESS" -> "PROCESS";
                case "BUSINESS_RULE" -> "RULE";
                default -> "POLICY";
            };
            String conceptName = "USE_CASE".equals(kind) ? "Process " + name : name;
            addConcept(concepts, neutralKind, conceptName, area,
                    stripTechnology(field(fact, "description")),
                    stripTechnologyFieldArray(fieldArray(fact, "actors")),
                    evidenceRefs, legacyLinks);

            for (String actor : stripTechnologyFieldArray(fieldArray(fact, "actors"))) {
                addConcept(concepts, "ACTOR", actor, area,
                        "Technology-neutral participant.",
                        List.of(actor), evidenceRefs, legacyLinks);
            }
            for (String rule : fieldArray(fact, "rules")) {
                addConcept(concepts, "RULE", stripTechnology(rule), area,
                        "Evidence-grounded business constraint.",
                        List.of("System"), evidenceRefs, legacyLinks);
            }
        }

        addInferredEntities(concepts, facts);
        addInferredEventsAndCommands(concepts, facts);

        List<AgnosticConceptFact> model = deduplicateConcepts(concepts);
        totals.bidirectionalLinks = model.stream()
                .mapToLong(concept -> concept.legacyLinks().size() * 2L)
                .sum();

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (AgnosticConceptFact concept : model) {
                writer.write("{\"kind\":\"AGNOSTIC_CONCEPT\"," + toJson(concept) + "}");
                writer.newLine();
            }
        }
        totals.leakageMatches = countLeakage(model);
        writeCheckpoint(checkpoint, Map.of("input", inputKey));
        countKinds(model, totals);
        return new AgnosticModelSummary(totals.businessFacts,
                totals.services, totals.processes, totals.rules, totals.actors,
                totals.entities, totals.events, totals.commands, totals.policies,
                totals.bidirectionalLinks, totals.leakageMatches,
                0, totals.leakageMatches > 0 ? 1 : 0);
    }

    private static void addConcept(Map<String, AgnosticConceptFact> concepts,
                                   String kind, String name, String area,
                                   String description, List<String> actors,
                                   List<String> evidenceRefs, List<String> legacyLinks) {
        if (name.isBlank()) return;
        String normalizedName = stripTechnology(normalizeName(name));
        if (normalizedName.isBlank()) return;
        String id = kind + ":" + normalizedName;
        String normalizedArea = stripTechnology(normalizeName(area));
        if (normalizedArea.isBlank()) normalizedArea = "General Business";
        AgnosticConceptFact existing = concepts.get(id);
        if (existing == null) {
            concepts.put(id, new AgnosticConceptFact(id, kind, normalizedName,
                    normalizedArea, stripTechnology(description),
                    distinct(actors), distinct(evidenceRefs), distinct(legacyLinks)));
        } else {
            concepts.put(id, new AgnosticConceptFact(existing.id(), existing.kind(),
                    existing.name(), existing.area(),
                    stripTechnology(existing.description()),
                    distinct(concat(existing.actors(), actors)),
                    distinct(concat(existing.evidenceRefs(), evidenceRefs)),
                    distinct(concat(existing.legacyLinks(), legacyLinks))));
        }
    }

    private static void addInferredEntities(Map<String, AgnosticConceptFact> concepts,
                                           List<String> facts) {
        for (String fact : facts) {
            if (!fact.contains("\"kind\":\"BUSINESS_CONCEPT\"")) continue;
            String name = field(fact, "name");
            String area = field(fact, "area");
            String kind = field(fact, "businessKind");
            if ("FUNCTIONAL_AREA".equals(kind) || "BUSINESS_RULE".equals(kind)) continue;
            Matcher entities = Pattern.compile(
                    "(?i)\\b(Order|Payment|Customer|Account|Invoice|Employee|Inventory|Stock|Policy|Request)\\b")
                    .matcher(name);
            if (entities.find()) {
                String entity = normalizeName(entities.group(1));
                addConcept(concepts, "ENTITY", entity, area,
                        "Technology-neutral domain entity.",
                        List.of("System"),
                        fieldArray(fact, "evidence"),
                        inferLegacyLinks(fact));
            }
        }
    }

    private static void addInferredEventsAndCommands(Map<String, AgnosticConceptFact> concepts,
                                                     List<String> facts) {
        for (String fact : facts) {
            if (!fact.contains("\"kind\":\"BUSINESS_CONCEPT\"")) continue;
            String name = stripTechnology(field(fact, "name"));
            String area = stripTechnology(field(fact, "area"));
            String kind = field(fact, "businessKind");
            if ("USE_CASE".equals(kind) || "PROCESS".equals(kind)) {
                addConcept(concepts, "COMMAND", "Request " + name, area,
                        "Technology-neutral command.",
                        List.of("End User"),
                        fieldArray(fact, "evidence"),
                        inferLegacyLinks(fact));
                addConcept(concepts, "EVENT", name + " Completed", area,
                        "Technology-neutral business outcome.",
                        List.of("System"),
                        fieldArray(fact, "evidence"),
                        inferLegacyLinks(fact));
            }
            if ("BUSINESS_RULE".equals(kind) || "PROCESS".equals(kind)) {
                addConcept(concepts, "POLICY", name + " Policy", area,
                        "Technology-neutral policy derived from evidence.",
                        List.of("System"),
                        fieldArray(fact, "evidence"),
                        inferLegacyLinks(fact));
            }
        }
    }

    private static List<AgnosticConceptFact> deduplicateConcepts(
            Map<String, AgnosticConceptFact> concepts) {
        return List.copyOf(concepts.values());
    }

    private static long countLeakage(List<AgnosticConceptFact> concepts) {
        long matches = 0;
        for (AgnosticConceptFact concept : concepts) {
            String text = (concept.name() + " " + concept.area() + " "
                    + concept.description()).toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]+", "");
            for (String term : List.of(
                    "java", "javax", "ejb", "struts", "jndi", "jdbc",
                    "db2", "syscat", "jpa", "springframework", "hibernate",
                    "servlet", "jsp", "preparedstatement", "callablestatement")) {
                if (!term.isBlank() && text.contains(term)) {
                    matches++;
                }
            }
        }
        return matches;
    }

    private static void countKinds(List<AgnosticConceptFact> concepts, Totals totals) {
        for (AgnosticConceptFact concept : concepts) {
            switch (concept.kind()) {
                case "BUSINESS_SERVICE" -> totals.services++;
                case "PROCESS" -> totals.processes++;
                case "RULE" -> totals.rules++;
                case "ACTOR" -> totals.actors++;
                case "ENTITY" -> totals.entities++;
                case "EVENT" -> totals.events++;
                case "COMMAND" -> totals.commands++;
                case "POLICY" -> totals.policies++;
                default -> { }
            }
        }
    }

    private List<String> readCatalogFacts(Path input) throws IOException {
        List<String> facts = new ArrayList<>();
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.isBlank()) facts.add(line);
                    }
                }
            }
        }
        return facts;
    }

    private String hashInput(Path input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String line : readCatalogFacts(input)) {
                digest.update(line.getBytes(StandardCharsets.UTF_8));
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

    private AgnosticModelSummary summarizeExisting(Path input, Path jsonl, long unchanged)
            throws IOException {
        List<AgnosticConceptFact> concepts = readAgnosticConcepts(jsonl);
        Totals totals = new Totals();
        totals.businessFacts = countInputFacts(input);
        totals.bidirectionalLinks = concepts.stream()
                .mapToLong(concept -> concept.legacyLinks().size() * 2L).sum();
        totals.leakageMatches = countLeakage(concepts);
        countKinds(concepts, totals);
        return new AgnosticModelSummary(totals.businessFacts,
                totals.services, totals.processes, totals.rules, totals.actors,
                totals.entities, totals.events, totals.commands, totals.policies,
                totals.bidirectionalLinks, totals.leakageMatches,
                unchanged, totals.leakageMatches > 0 ? 1 : 0);
    }

    private static long countInputFacts(Path input) throws IOException {
        long count = 0;
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (var lines = Files.lines(path, StandardCharsets.UTF_8)) {
                    count += lines.count();
                }
            }
        }
        return count;
    }

    private static List<AgnosticConceptFact> readAgnosticConcepts(Path jsonl) throws IOException {
        List<AgnosticConceptFact> concepts = new ArrayList<>();
        if (!Files.exists(jsonl)) return concepts;
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String kind = field(line, "neutralKind");
                if (kind.isBlank()) kind = field(line, "conceptKind");
                String name = field(line, "name");
                if (!kind.isBlank() && !name.isBlank()) {
                    concepts.add(new AgnosticConceptFact(
                            field(line, "id"), kind, name, field(line, "area"),
                            field(line, "description"), fieldArray(line, "actors"),
                            fieldArray(line, "evidenceRefs"),
                            fieldArray(line, "legacyLinks")));
                }
            }
        }
        return concepts;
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

    private static String toJson(AgnosticConceptFact concept) {
        return "\"id\":\"" + escape(concept.id())
                + "\",\"conceptKind\":\"" + escape(concept.kind())
                + "\",\"neutralKind\":\"" + escape(concept.kind())
                + "\",\"name\":\"" + escape(concept.name())
                + "\",\"area\":\"" + escape(concept.area())
                + "\",\"description\":\"" + escape(concept.description())
                + "\",\"actors\":" + toStringArray(concept.actors())
                + ",\"evidenceRefs\":" + toStringArray(concept.evidenceRefs())
                + ",\"legacyLinks\":" + toStringArray(concept.legacyLinks()) + "}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(AgnosticModelService::escape).toList()) + "\"]";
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
        long businessFacts;
        long services;
        long processes;
        long rules;
        long actors;
        long entities;
        long events;
        long commands;
        long policies;
        long bidirectionalLinks;
        long leakageMatches;
    }
    private static String stripTechnology(String value) {
        if (value == null) return "";
        String stripped = value;
        for (String term : LEAKAGE_TERMS) {
            stripped = stripped.replaceAll("(?i)\\b" + Pattern.quote(term) + "\\b", "");
        }
        stripped = stripped.replaceAll("(?i)(Dao|Bean|EJB|JNDI|JDBC|DB2|Spring|Struts|Servlet)", "");
        return normalizeName(stripped);
    }

    private static List<String> stripTechnologyFieldArray(List<String> values) {
        List<String> stripped = new ArrayList<>();
        for (String value : values) {
            String normalized = stripTechnology(value);
            if (!normalized.isBlank()) stripped.add(normalized);
        }
        return stripped.isEmpty() ? List.of("System") : distinct(stripped);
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

    private static List<String> inferLegacyLinks(String fact) {
        List<String> links = new ArrayList<>();
        for (String evidence : fieldArray(fact, "evidence")) {
            if (!evidence.isBlank()) links.add(evidence);
        }
        return distinct(links);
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
}

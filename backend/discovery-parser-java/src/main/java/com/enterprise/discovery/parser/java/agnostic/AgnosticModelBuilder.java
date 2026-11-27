package com.enterprise.discovery.parser.java.agnostic;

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

public final class AgnosticModelBuilder {
    private static final Set<String> LEAKAGE = Set.of(
            "java", "javax", "ejb", "struts", "jndi", "jdbc", "db2",
            "syscat", "spring", "hibernate", "jsp", "servlet",
            "preparedstatement", "callablestatement", "actionform",
            "httpservletrequest", "initialcontext", "varchar", "with ur",
            "tb_cli_01");

    public AgnosticModelSummary build(Path inputDirectory, Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        List<String> facts = readJsonl(inputDirectory);
        Map<String, AgnosticConceptArtifact> concepts = new LinkedHashMap<>();
        Totals totals = new Totals();
        totals.businessFacts = facts.size();

        for (String fact : facts) {
            String kind = field(fact, "conceptKind");
            if (kind.isBlank()) kind = field(fact, "kind");
            if (kind.isBlank()) continue;
            String name = stripTechnology(field(fact, "name"));
            String area = stripTechnology(field(fact, "functionalArea"));
            if (area.isBlank()) area = stripTechnology(field(fact, "area"));
            if (name.isBlank()) continue;

            String neutralKind = switch (kind) {
                case "BUSINESS_SERVICE" -> "BUSINESS_SERVICE";
                case "FUNCTIONAL_AREA", "BUSINESS_CAPABILITY" -> "BUSINESS_SERVICE";
                case "USE_CASE", "PROCESS" -> "PROCESS";
                case "BUSINESS_RULE" -> "RULE";
                default -> "POLICY";
            };
            List<String> evidence = fieldArray(fact, "evidenceRefs");
            if (evidence.isEmpty()) evidence = fieldArray(fact, "evidence");
            add(concepts, neutralKind, name, area,
                    stripTechnology(field(fact, "description")),
                    fieldArray(fact, "actors"), evidence, evidence);

            for (String actor : fieldArray(fact, "actors")) {
                add(concepts, "ACTOR", stripTechnology(actor), area,
                        "Technology-neutral participant.",
                        List.of(stripTechnology(actor)), evidence, evidence);
            }
        }

        for (String fact : facts) {
            String area = stripTechnology(field(fact, "functionalArea"));
            if (area.isBlank()) area = stripTechnology(field(fact, "area"));
            String name = stripTechnology(field(fact, "name"));
            String kind = field(fact, "conceptKind");
            if ("USE_CASE".equals(kind) || "PROCESS".equals(kind)) {
                if (!name.isBlank()) {
                    add(concepts, "COMMAND", "Request " + name, area,
                            "Technology-neutral command.",
                            List.of("End User"), List.of(), List.of());
                    add(concepts, "EVENT", name + " Completed", area,
                            "Technology-neutral domain event.",
                            List.of("System"), List.of(), List.of());
                }
            }
        }

        String[] entityNames = {"Order", "Customer", "Payment", "Invoice",
                "Account", "Employee", "Inventory", "Policy", "Request"};
        for (AgnosticConceptArtifact concept : List.copyOf(concepts.values())) {
            for (String entityName : entityNames) {
                if (concept.name().toLowerCase(Locale.ROOT)
                        .contains(entityName.toLowerCase(Locale.ROOT))
                        || concept.area().toLowerCase(Locale.ROOT)
                        .contains(entityName.toLowerCase(Locale.ROOT))) {
                    add(concepts, "ENTITY", entityName, concept.area(),
                            "Technology-neutral domain entity.",
                            List.of("System"), concept.evidenceRefs(),
                            concept.legacyLinks());
                }
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (AgnosticConceptArtifact concept : concepts.values()) {
                writer.write(toJson(concept));
                writer.newLine();
            }
        }
        writeTechnologyModel(outputJsonl.toAbsolutePath().getParent()
                .resolve("technology_agnostic_model.json"), concepts.values());

        count(concepts.values(), totals);
        totals.leakageMatches = countLeakage(concepts.values());
        totals.bidirectionalLinks = concepts.values().stream()
                .mapToLong(concept -> concept.legacyLinks().size() * 2L).sum();
        return new AgnosticModelSummary(totals.businessFacts,
                totals.services, totals.processes, totals.rules,
                totals.actors, totals.entities, totals.events,
                totals.commands, totals.policies,
                totals.leakageMatches, totals.bidirectionalLinks);
    }

    private static void add(Map<String, AgnosticConceptArtifact> concepts,
                            String kind, String name, String area,
                            String description, List<String> actors,
                            List<String> evidence, List<String> legacy) {
        if (name.isBlank()) return;
        String normalized = normalize(name);
        if (normalized.isBlank()) return;
        String id = kind + ":" + normalized;
        AgnosticConceptArtifact existing = concepts.get(id);
        if (existing == null) {
            concepts.put(id, new AgnosticConceptArtifact(
                    id, kind, normalized, normalize(area), stripTechnology(description),
                    distinct(actors), distinct(evidence), distinct(legacy),
                    Sha256.hash(id)));
        } else {
            concepts.put(id, new AgnosticConceptArtifact(existing.conceptId(),
                    existing.kind(), existing.name(), existing.area(),
                    existing.description(),
                    distinct(concat(existing.actors(), actors)),
                    distinct(concat(existing.evidenceRefs(), evidence)),
                    distinct(concat(existing.legacyLinks(), legacy)),
                    existing.sha256()));
        }
    }

    private static String stripTechnology(String value) {
        if (value == null) return "";
        String result = value;
        for (String term : LEAKAGE) {
            result = result.replaceAll("(?i)(^|[^A-Za-z0-9])" + term
                    + "(?=$|[^A-Za-z0-9])", "$1");
        }
        result = result.replaceAll("(?i)(Dao|Bean|EJB|JNDI|JDBC|DB2|Spring|Struts|Servlet|JSP)", "");
        return normalize(result);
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

    private static long countLeakage(Iterable<AgnosticConceptArtifact> concepts) {
        long count = 0;
        for (AgnosticConceptArtifact concept : concepts) {
            String text = (concept.name() + " " + concept.area() + " "
                    + concept.description()).toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]+", "");
            for (String term : LEAKAGE) {
                if (text.contains(term)) count++;
            }
        }
        return count;
    }

    private static void count(Iterable<AgnosticConceptArtifact> concepts, Totals totals) {
        for (AgnosticConceptArtifact concept : concepts) {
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

    private static void writeTechnologyModel(Path path,
                                             Iterable<AgnosticConceptArtifact> concepts)
            throws IOException {
        List<String> entries = new ArrayList<>();
        for (AgnosticConceptArtifact concept : concepts) {
            entries.add(toJson(concept));
        }
        try (BufferedWriter writer = Files.newBufferedWriter(path,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            writer.write("{\"kind\":\"TECHNOLOGY_AGNOSTIC_MODEL\",\"concepts\":[");
            writer.write(String.join(",", entries));
            writer.write("]}");
            writer.newLine();
        }
    }

    private static List<String> readJsonl(Path inputDirectory) throws IOException {
        List<String> facts = new ArrayList<>();
        try (var paths = Files.walk(inputDirectory)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains("\"kind\":\"BUSINESS_CONCEPT\"")
                                || line.contains("\"conceptKind\":\"")) facts.add(line);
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

    private static String toJson(AgnosticConceptArtifact concept) {
        return "{\"kind\":\"AGNOSTIC_CONCEPT\",\"conceptId\":\"" + escape(concept.conceptId())
                + "\",\"conceptKind\":\"" + escape(concept.kind())
                + "\",\"name\":\"" + escape(concept.name())
                + "\",\"area\":\"" + escape(concept.area())
                + "\",\"description\":\"" + escape(concept.description())
                + "\",\"actors\":" + toArray(concept.actors())
                + ",\"evidenceRefs\":" + toArray(concept.evidenceRefs())
                + ",\"legacyLinks\":" + toArray(concept.legacyLinks())
                + ",\"sha256\":\"" + escape(concept.sha256()) + "\"}";
    }

    private static String toArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(AgnosticModelBuilder::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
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
        long leakageMatches;
        long bidirectionalLinks;
    }
}

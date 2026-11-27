package com.enterprise.discovery.parser.java.modernization;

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

public final class ModernizationDddBuilder {
    public ModernizationSummary build(Path inputDirectory, Path outputDirectory) throws IOException {
        Files.createDirectories(outputDirectory);
        List<String> facts = readJsonl(inputDirectory);
        Map<String, ContextData> contexts = new LinkedHashMap<>();
        List<DddArtifact> artifacts = new ArrayList<>();

        for (String fact : facts) {
            if (!fact.contains("\"kind\":\"AGNOSTIC_CONCEPT\"")
                    && !fact.contains("\"kind\":\"BUSINESS_CONCEPT\"")) continue;
            String kind = firstField(fact, "conceptKind", "neutralKind", "businessKind");
            String name = field(fact, "name");
            String area = firstField(fact, "area", "functionalArea");
            if (name.isBlank()) continue;
            String contextName = inferContext(area, name);
            ContextData context = contexts.computeIfAbsent(contextName,
                    key -> new ContextData(contextName, new LinkedHashMap<>()));
            List<String> evidence = fieldArray(fact, "evidenceRefs");
            if (evidence.isEmpty()) evidence = fieldArray(fact, "evidence");
            List<String> legacy = fieldArray(fact, "legacyLinks");

            if ("ENTITY".equals(kind)) {
                context.aggregates().putIfAbsent(name,
                        new AggregateData(name, new ArrayList<>(), new ArrayList<>(),
                                evidence, legacy));
                artifacts.add(new DddArtifact("AGGREGATE",
                        "aggregate:" + contextName + ":" + name,
                        name, contextName,
                        "Candidate aggregate inferred from domain entity.",
                        List.of(name), List.of(), List.of(),
                        evidence, legacy, Sha256.hash(contextName + "|" + name)));
            }
            if ("BUSINESS_SERVICE".equals(kind) || "PROCESS".equals(kind)
                    || "COMMAND".equals(kind)) {
                String aggregateName = inferAggregate(name, area);
                List<String> aggregateEvidence = List.copyOf(evidence);
                List<String> aggregateLegacy = List.copyOf(legacy);
                AggregateData aggregate = context.aggregates().computeIfAbsent(
                        aggregateName, key -> new AggregateData(
                                key, new ArrayList<>(), new ArrayList<>(),
                                aggregateEvidence, aggregateLegacy));
                if ("COMMAND".equals(kind)) aggregate.commands().add(name);
                String artifactKind = "BUSINESS_SERVICE".equals(kind)
                        ? "CANDIDATE_SERVICE" : "COMMAND".equals(kind) ? "COMMAND" : "PROCESS";
                artifacts.add(new DddArtifact(artifactKind,
                        "service:" + contextName + ":" + name,
                        name, contextName,
                        "Candidate modernization component.",
                        List.of(aggregateName),
                        "COMMAND".equals(kind) ? List.of(name) : List.of(),
                        List.of(), evidence, legacy,
                        Sha256.hash(contextName + "|" + artifactKind + "|" + name)));
            }
            if ("EVENT".equals(kind)) {
                String aggregateName = inferAggregate(name, area);
                List<String> aggregateEvidence = List.copyOf(evidence);
                List<String> aggregateLegacy = List.copyOf(legacy);
                AggregateData aggregate = context.aggregates().computeIfAbsent(
                        aggregateName, key -> new AggregateData(
                                key, new ArrayList<>(), new ArrayList<>(),
                                aggregateEvidence, aggregateLegacy));
                aggregate.events().add(name);
                artifacts.add(new DddArtifact("DOMAIN_EVENT",
                        "event:" + contextName + ":" + name,
                        name, contextName,
                        "Candidate domain event.",
                        List.of(aggregateName), List.of(), List.of(name),
                        evidence, legacy,
                        Sha256.hash(contextName + "|EVENT|" + name)));
            }
        }

        for (ContextData context : contexts.values()) {
            artifacts.add(new DddArtifact("BOUNDED_CONTEXT",
                    "context:" + context.name(), context.name(), context.name(),
                    "Candidate DDD bounded context.",
                    List.copyOf(context.aggregates().keySet()),
                    List.of(), List.of(),
                    evidenceForContext(context),
                    legacyForContext(context),
                    Sha256.hash(context.name())));
        }

        int contextsCount = contexts.size();
        int aggregatesCount = contexts.values().stream()
                .mapToInt(context -> context.aggregates().size()).sum();
        int eventsCount = artifacts.stream()
                .filter(artifact -> artifact.kind().equals("DOMAIN_EVENT")).mapToInt(artifact -> 1).sum();
        int candidateServices = artifacts.stream()
                .filter(artifact -> artifact.kind().equals("CANDIDATE_SERVICE")).mapToInt(artifact -> 1).sum();

        writeArtifacts(outputDirectory.resolve("ddd-modernization.jsonl"), artifacts);
        writeContextMap(outputDirectory.resolve("context-map.jsonl"), contexts);
        writeOpenApi(outputDirectory.resolve("openapi.yaml"), contexts);
        writeAsyncApi(outputDirectory.resolve("asyncapi.yaml"), contexts);

        long evidenceLinks = artifacts.stream()
                .mapToLong(artifact -> artifact.evidenceRefs().size()
                        + artifact.legacyLinks().size()).sum();
        long unresolved = contexts.values().stream()
                .filter(context -> context.aggregates().isEmpty()).count();
        long relationships = contexts.size() <= 1 ? 0
                : contexts.size() * (contexts.size() - 1) / 2;
        return new ModernizationSummary(facts.size(), contextsCount, aggregatesCount,
                eventsCount, relationships, candidateServices, 1, 1,
                evidenceLinks, unresolved);
    }

    private static String inferContext(String area, String name) {
        String value = (area + " " + name).toLowerCase(Locale.ROOT);
        if (value.contains("order") || value.contains("sale")) return "Order Management";
        if (value.contains("payment") || value.contains("invoice")
                || value.contains("billing")) return "Payment";
        if (value.contains("customer") || value.contains("account")) return "Customer";
        if (value.contains("inventory") || value.contains("stock")) return "Inventory";
        if (value.contains("employee") || value.contains("personnel")) return "People";
        if (value.contains("authorization") || value.contains("policy")) return "Authorization";
        return normalize(area).isBlank() ? "General Domain" : normalize(area);
    }

    private static String inferAggregate(String name, String area) {
        String value = (name + " " + area).toLowerCase(Locale.ROOT);
        if (value.contains("order")) return "Order";
        if (value.contains("payment")) return "Payment";
        if (value.contains("invoice")) return "Invoice";
        if (value.contains("customer")) return "Customer";
        if (value.contains("account")) return "Account";
        if (value.contains("inventory") || value.contains("stock")) return "InventoryItem";
        if (value.contains("employee")) return "Employee";
        return normalize(area).isBlank() ? "CoreDomain" : normalize(area) + "Aggregate";
    }

    private static List<String> evidenceForContext(ContextData context) {
        Set<String> evidence = new LinkedHashSet<>();
        for (AggregateData aggregate : context.aggregates().values()) {
            evidence.addAll(aggregate.evidence);
        }
        return List.copyOf(evidence);
    }

    private static List<String> legacyForContext(ContextData context) {
        Set<String> links = new LinkedHashSet<>();
        for (AggregateData aggregate : context.aggregates().values()) {
            links.addAll(aggregate.legacyLinks);
        }
        return List.copyOf(links);
    }

    private static void writeArtifacts(Path path,
                                       List<DddArtifact> artifacts) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (DddArtifact artifact : artifacts) {
                writer.write(toJson(artifact));
                writer.newLine();
            }
        }
    }

    private static void writeContextMap(Path path,
                                        Map<String, ContextData> contexts) throws IOException {
        List<String> contextsList = new ArrayList<>(contexts.keySet());
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int index = 0; index < contextsList.size(); index++) {
                for (int target = index + 1; target < contextsList.size(); target++) {
                    writer.write("{\"kind\":\"CONTEXT_RELATIONSHIP\",\"from\":\""
                            + escape(contextsList.get(index)) + "\",\"to\":\""
                            + escape(contextsList.get(target))
                            + "\",\"relationship\":\"INTEGRATION\"}");
                    writer.newLine();
                }
            }
        }
    }

    private static void writeOpenApi(Path path,
                                     Map<String, ContextData> contexts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("openapi: 3.1.0");
        lines.add("info:");
        lines.add("  title: Candidate Legacy Modernization APIs");
        lines.add("  version: 0.1.0");
        lines.add("paths:");
        for (ContextData context : contexts.values()) {
            lines.add("  /" + slug(context.name()) + ":");
            lines.add("    get:");
            lines.add("      summary: Read " + context.name());
            lines.add("      operationId: read" + identifier(context.name()));
            lines.add("      responses:");
            lines.add("        '200':");
            lines.add("          description: Success");
        }
        writeLines(path, lines);
    }

    private static void writeAsyncApi(Path path,
                                      Map<String, ContextData> contexts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("asyncapi: 3.0.0");
        lines.add("info:");
        lines.add("  title: Candidate Domain Events");
        lines.add("  version: 0.1.0");
        lines.add("channels:");
        for (ContextData context : contexts.values()) {
            for (AggregateData aggregate : context.aggregates().values()) {
                for (String event : aggregate.events()) {
                    lines.add("  " + slug(context.name()) + "." + slug(event) + ":");
                    lines.add("    messages:");
                    lines.add("      " + identifier(event) + ":");
                    lines.add("        name: " + event);
                }
            }
        }
        writeLines(path, lines);
    }

    private static void writeLines(Path path, List<String> lines) throws IOException {
        Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : lines) writer.write(line + "\n");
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
                        if (!line.isBlank()) facts.add(line);
                    }
                }
            }
        }
        return facts;
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String[] parts = value.trim().replaceAll("([a-z])([A-Z])", "$1 $2")
                .replaceAll("[^A-Za-z0-9]+", " ")
                .trim().split("\\s+");
        if (parts.length == 0) return "";
        List<String> result = new ArrayList<>();
        for (String part : parts) {
            if (!part.isBlank()) result.add(part.substring(0, 1).toUpperCase(Locale.ROOT)
                    + part.substring(1));
        }
        return String.join(" ", result);
    }

    private static String slug(String value) {
        return normalize(value).replace(' ', '-').toLowerCase(Locale.ROOT);
    }

    private static String identifier(String value) {
        StringBuilder result = new StringBuilder();
        for (String part : normalize(value).split(" ")) {
            if (!part.isBlank()) result.append(Character.toUpperCase(part.charAt(0)))
                    .append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return result.toString();
    }

    private static String firstField(String line, String... names) {
        for (String name : names) {
            String value = field(line, name);
            if (!value.isBlank()) return value;
        }
        return "";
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

    private static String toJson(DddArtifact artifact) {
        return "{\"kind\":\"DDD_FACT\",\"dddKind\":\"" + escape(artifact.kind())
                + "\",\"id\":\"" + escape(artifact.id())
                + "\",\"name\":\"" + escape(artifact.name())
                + "\",\"boundedContext\":\"" + escape(artifact.boundedContext())
                + "\",\"description\":\"" + escape(artifact.description())
                + "\",\"aggregates\":" + toArray(artifact.aggregates())
                + ",\"commands\":" + toArray(artifact.commands())
                + ",\"events\":" + toArray(artifact.events())
                + ",\"evidenceRefs\":" + toArray(artifact.evidenceRefs())
                + ",\"legacyLinks\":" + toArray(artifact.legacyLinks())
                + ",\"sha256\":\"" + escape(artifact.sha256()) + "\"}";
    }

    private static String toArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(ModernizationDddBuilder::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record ContextData(String name, Map<String, AggregateData> aggregates) {
    }

    private record AggregateData(String name, List<String> commands,
                                 List<String> events,
                                 List<String> evidence,
                                 List<String> legacyLinks) {
    }
}

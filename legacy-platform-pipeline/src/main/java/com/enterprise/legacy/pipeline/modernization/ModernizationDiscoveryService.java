package com.enterprise.legacy.pipeline.modernization;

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

public final class ModernizationDiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".modernization-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".ddd-modernization.jsonl";
    private static final String OPENAPI_SUFFIX = ".openapi.yaml";
    private static final String ASYNCAPI_SUFFIX = ".asyncapi.yaml";

    public ModernizationSummary discover(Path inputDirectory, Path outputDirectory) throws IOException {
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

        List<String> facts = readJsonl(input);
        Map<String, Context> contexts = new LinkedHashMap<>();
        List<DddFact> dddFacts = new ArrayList<>();
        Totals totals = new Totals();

        for (String fact : facts) {
            if (!fact.contains("\"kind\":\"AGNOSTIC_CONCEPT\"")) continue;
            String kind = firstField(fact, "conceptKind", "neutralKind");
            String name = field(fact, "name");
            String area = normalize(field(fact, "area"));
            if (name.isBlank()) continue;

            String contextName = inferContext(area, name);
            Context context = contexts.computeIfAbsent(contextName,
                    key -> new Context(contextName, new LinkedHashMap<>()));
            if ("ENTITY".equals(kind)) {
                String aggregateId = "aggregate:" + contextName + ":" + name;
                context.aggregates().putIfAbsent(name,
                        new Aggregate(name, new ArrayList<>(), new ArrayList<>(),
                                fieldArray(fact, "evidenceRefs"),
                                fieldArray(fact, "legacyLinks")));
                dddFacts.add(new DddFact("AGGREGATE", aggregateId, name, contextName,
                        "Candidate aggregate inferred from a domain entity.",
                        List.of(name),
                        List.of(), List.of(),
                        fieldArray(fact, "evidenceRefs"),
                        fieldArray(fact, "legacyLinks")));
                totals.aggregates++;
            }

            if ("BUSINESS_SERVICE".equals(kind) || "PROCESS".equals(kind)
                    || "COMMAND".equals(kind)) {
                String aggregateName = inferAggregateName(name, area);
                Aggregate aggregate = context.aggregates().computeIfAbsent(
                        aggregateName,
                        key -> new Aggregate(key, new ArrayList<>(), new ArrayList<>(),
                                fieldArray(fact, "evidenceRefs"),
                                fieldArray(fact, "legacyLinks")));
                if ("COMMAND".equals(kind)) aggregate.commands().add(name);
                if ("PROCESS".equals(kind)) aggregate.commands().add("Execute " + name);

                dddFacts.add(new DddFact(
                        "BUSINESS_SERVICE".equals(kind) ? "CANDIDATE_SERVICE"
                                : "COMMAND".equals(kind) ? "COMMAND" : "PROCESS",
                        "service:" + contextName + ":" + name,
                        name,
                        contextName,
                        "Candidate modernization component derived from the neutral model.",
                        List.of(aggregateName),
                        "COMMAND".equals(kind) ? List.of(name) : List.of(),
                        List.of(),
                        fieldArray(fact, "evidenceRefs"),
                        fieldArray(fact, "legacyLinks")));
                if ("BUSINESS_SERVICE".equals(kind)) totals.candidateServices++;
                if ("PROCESS".equals(kind)) totals.candidateServices++;
            }

            if ("EVENT".equals(kind)) {
                String aggregateName = inferAggregateName(name, area);
                Context contextRef = contexts.computeIfAbsent(contextName,
                        key -> new Context(contextName, new LinkedHashMap<>()));
                Aggregate aggregate = contextRef.aggregates().computeIfAbsent(
                        aggregateName,
                        key -> new Aggregate(key, new ArrayList<>(), new ArrayList<>(),
                                fieldArray(fact, "evidenceRefs"),
                                fieldArray(fact, "legacyLinks")));
                aggregate.events().add(name);
                dddFacts.add(new DddFact("DOMAIN_EVENT",
                        "event:" + contextName + ":" + name,
                        name, contextName,
                        "Candidate domain event.",
                        List.of(aggregateName), List.of(), List.of(name),
                        fieldArray(fact, "evidenceRefs"),
                        fieldArray(fact, "legacyLinks")));
                totals.domainEvents++;
            }
        }

        Map<String, Set<String>> contextMap = buildContextMap(contexts);
        List<ContextRelationship> relationships = new ArrayList<>();
        for (var entry : contextMap.entrySet()) {
            for (String target : entry.getValue()) {
                relationships.add(new ContextRelationship(
                        entry.getKey(), target, "INTEGRATION",
                        List.of("shared domain concepts")));
            }
        }
        totals.contextRelationships = relationships.size();

        for (var context : contexts.values()) {
            if (context.aggregates().isEmpty()) totals.unresolvedBoundaries++;
            dddFacts.add(new DddFact("BOUNDED_CONTEXT",
                    "context:" + context.name(), context.name(), context.name(),
                    "Candidate DDD bounded context.",
                    List.copyOf(context.aggregates().keySet()),
                    List.of(), List.of(),
                    evidenceForContext(context),
                    legacyForContext(context)));
            totals.boundedContexts++;
        }

        writeJsonl(jsonl, dddFacts);
        writeRelationships(outputDirectory.resolve(
                input.getFileName() + ".context-map.jsonl"), relationships);
        writeOpenApi(outputDirectory.resolve(input.getFileName() + OPENAPI_SUFFIX),
                contexts);
        writeAsyncApi(outputDirectory.resolve(input.getFileName() + ASYNCAPI_SUFFIX),
                contexts);
        totals.openApiDrafts = contexts.isEmpty() ? 0 : 1;
        totals.asyncApiDrafts = contexts.isEmpty() ? 0 : 1;
        totals.evidenceLinks = dddFacts.stream()
                .mapToLong(fact -> fact.evidenceRefs().size() + fact.legacyLinks().size())
                .sum();

        writeCheckpoint(checkpoint, Map.of("input", inputKey));
        return new ModernizationSummary(facts.size(),
                totals.boundedContexts, totals.aggregates, totals.domainEvents,
                totals.contextRelationships, totals.candidateServices,
                totals.openApiDrafts, totals.asyncApiDrafts,
                totals.evidenceLinks, totals.unresolvedBoundaries,
                0, 0);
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

    private static String inferAggregateName(String name, String area) {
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

    private static Map<String, Set<String>> buildContextMap(Map<String, Context> contexts) {
        Map<String, Set<String>> map = new LinkedHashMap<>();
        List<Context> sorted = new ArrayList<>(contexts.values());
        for (int index = 0; index < sorted.size(); index++) {
            Context left = sorted.get(index);
            Set<String> targets = new LinkedHashSet<>();
            for (int next = index + 1; next < sorted.size(); next++) {
                targets.add(sorted.get(next).name());
            }
            map.put(left.name(), targets);
        }
        return map;
    }

    private static List<String> evidenceForContext(Context context) {
        Set<String> evidence = new LinkedHashSet<>();
        for (Aggregate aggregate : context.aggregates().values()) {
            evidence.addAll(aggregate.evidence());
        }
        return List.copyOf(evidence);
    }

    private static List<String> legacyForContext(Context context) {
        Set<String> links = new LinkedHashSet<>();
        for (Aggregate aggregate : context.aggregates().values()) {
            links.addAll(aggregate.legacyLinks());
        }
        return List.copyOf(links);
    }

    private void writeJsonl(Path path, List<DddFact> facts) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (DddFact fact : facts) {
                writer.write("{\"kind\":\"DDD_FACT\"," + toJson(fact) + "}");
                writer.newLine();
            }
        }
    }

    private void writeRelationships(Path path,
                                    List<ContextRelationship> relationships) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (ContextRelationship relationship : relationships) {
                writer.write("{\"kind\":\"CONTEXT_RELATIONSHIP\""
                        + ",\"from\":\"" + escape(relationship.from())
                        + "\",\"to\":\"" + escape(relationship.to())
                        + "\",\"relationship\":\"" + escape(relationship.type())
                        + "\",\"notes\":" + toStringArray(relationship.notes()) + "}");
                writer.newLine();
            }
        }
    }

    private void writeOpenApi(Path path, Map<String, Context> contexts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("openapi: 3.1.0");
        lines.add("info:");
        lines.add("  title: Candidate Legacy Modernization APIs");
        lines.add("  version: 0.1.0");
        lines.add("paths:");
        for (Context context : contexts.values()) {
            String route = slug(context.name());
            lines.add("  /" + route + ":");
            lines.add("    get:");
            lines.add("      summary: Read " + context.name());
            lines.add("      operationId: read" + identifier(context.name()));
            lines.add("      responses:");
            lines.add("        '200':");
            lines.add("          description: Success");
        }
        writeLines(path, lines);
    }

    private void writeAsyncApi(Path path, Map<String, Context> contexts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("asyncapi: 3.0.0");
        lines.add("info:");
        lines.add("  title: Candidate Domain Events");
        lines.add("  version: 0.1.0");
        lines.add("channels:");
        for (Context context : contexts.values()) {
            for (Aggregate aggregate : context.aggregates().values()) {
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

    private static String slug(String value) {
        return normalize(value).replace(' ', '-').toLowerCase(Locale.ROOT).replace("--", "-");
    }

    private static String identifier(String value) {
        String[] parts = normalize(value).split(" ");
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (!part.isBlank()) result.append(Character.toUpperCase(part.charAt(0)))
                    .append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return result.toString();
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
                    + part.substring(1));
        }
        return String.join(" ", normalized);
    }

    private List<String> readJsonl(Path input) throws IOException {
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
            for (String line : readJsonl(input)) {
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

    private void writeLines(Path path, List<String> lines) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
        }
    }

    private ModernizationSummary summarizeExisting(Path input, Path jsonl, long unchanged)
            throws IOException {
        List<String> lines = Files.readAllLines(jsonl, StandardCharsets.UTF_8);
        Totals totals = new Totals();
        totals.boundedContexts = lines.stream()
                .filter(line -> line.contains("\"dddKind\":\"BOUNDED_CONTEXT\"")).count();
        totals.aggregates = lines.stream()
                .filter(line -> line.contains("\"dddKind\":\"AGGREGATE\"")).count();
        totals.domainEvents = lines.stream()
                .filter(line -> line.contains("\"dddKind\":\"DOMAIN_EVENT\"")).count();
        totals.candidateServices = lines.stream()
                .filter(line -> line.contains("\"dddKind\":\"CANDIDATE_SERVICE\"")
                        || line.contains("\"dddKind\":\"PROCESS\"")).count();
        String jsonlName = jsonl.getFileName().toString();
        String prefix = jsonlName.endsWith(".ddd-modernization.jsonl")
                ? jsonlName.substring(0, jsonlName.length() - ".ddd-modernization.jsonl".length())
                : "model";
        totals.openApiDrafts = Files.exists(jsonl.resolveSibling(prefix + OPENAPI_SUFFIX)) ? 1 : 0;
        totals.asyncApiDrafts = Files.exists(jsonl.resolveSibling(prefix + ASYNCAPI_SUFFIX)) ? 1 : 0;
        return new ModernizationSummary(countJsonl(input),
                totals.boundedContexts, totals.aggregates, totals.domainEvents,
                totals.contextRelationships, totals.candidateServices,
                totals.openApiDrafts, totals.asyncApiDrafts,
                totals.evidenceLinks, totals.unresolvedBoundaries,
                unchanged, 0);
    }

    private static long countJsonl(Path input) throws IOException {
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

    private static String field(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"(.*?)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String firstField(String line, String... names) {
        for (String name : names) {
            String value = field(line, name);
            if (!value.isBlank()) return value;
        }
        return "";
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

    private static String toJson(DddFact fact) {
        return "\"dddKind\":\"" + escape(fact.kind())
                + "\",\"id\":\"" + escape(fact.id())
                + "\",\"name\":\"" + escape(fact.name())
                + "\",\"boundedContext\":\"" + escape(fact.boundedContext())
                + "\",\"description\":\"" + escape(fact.description())
                + "\",\"aggregates\":" + toStringArray(fact.aggregates())
                + ",\"commands\":" + toStringArray(fact.commands())
                + ",\"events\":" + toStringArray(fact.events())
                + ",\"evidenceRefs\":" + toStringArray(fact.evidenceRefs())
                + ",\"legacyLinks\":" + toStringArray(fact.legacyLinks()) + "}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(ModernizationDiscoveryService::escape).toList()) + "\"]";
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

    private record Context(String name, Map<String, Aggregate> aggregates) {
    }

    private record Aggregate(String name, List<String> commands, List<String> events,
                             List<String> evidence, List<String> legacyLinks) {
    }

    private record ContextRelationship(String from, String to, String type,
                                       List<String> notes) {
    }

    private static final class Totals {
        long boundedContexts;
        long aggregates;
        long domainEvents;
        long contextRelationships;
        long candidateServices;
        long openApiDrafts;
        long asyncApiDrafts;
        long evidenceLinks;
        long unresolvedBoundaries;
    }
}

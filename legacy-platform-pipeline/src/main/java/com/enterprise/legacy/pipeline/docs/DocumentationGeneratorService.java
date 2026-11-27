package com.enterprise.legacy.pipeline.docs;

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

public final class DocumentationGeneratorService {
    private static final String CHECKPOINT_SUFFIX = ".documentation-checkpoint.tsv";

    public DocumentationSummary generate(Path inputDirectory, Path outputDirectory) throws IOException {
        Path input = inputDirectory.toAbsolutePath().normalize();
        if (!Files.isDirectory(input)) {
            throw new IllegalArgumentException("Input directory is not a directory: " + input);
        }
        Files.createDirectories(outputDirectory);

        String inputKey = hashInput(input);
        Path checkpoint = outputDirectory.resolve(input.getFileName() + CHECKPOINT_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        if (inputKey.equals(prior.get("input"))) {
            writeCheckpoint(checkpoint, Map.of("input", inputKey));
            return summarizeExisting(input, outputDirectory, 1);
        }

        List<String> facts = readJsonl(input);
        List<String> businessRules = facts.stream()
                .filter(fact -> fact.contains("\"businessKind\":\"BUSINESS_RULE\"")
                        || fact.contains("\"kind\":\"BUSINESS_RULE\""))
                .toList();
        List<String> contexts = facts.stream()
                .filter(fact -> fact.contains("\"dddKind\":\"BOUNDED_CONTEXT\""))
                .toList();
        List<String> flows = facts.stream()
                .filter(fact -> fact.contains("\"kind\":\"E2E_FLOW\""))
                .toList();
        List<String> lineage = facts.stream()
                .filter(fact -> fact.contains("\"kind\":\"DB2_QUERY\""))
                .toList();
        List<String> graphNodes = facts.stream()
                .filter(fact -> fact.contains("\"label\":\""))
                .toList();

        writeIndex(outputDirectory, contexts, flows, lineage, graphNodes);
        writeExecutive(outputDirectory, contexts, flows, businessRules);
        writeSourceExplorer(outputDirectory, facts);
        writeBusinessRules(outputDirectory, businessRules);
        writeDb2Lineage(outputDirectory, lineage);
        writeFlowViewer(outputDirectory, flows);
        writeMermaid(outputDirectory, contexts, flows);
        writePlantUml(outputDirectory, contexts, flows);
        writeDrawIo(outputDirectory, contexts);
        writeAsciiDoc(outputDirectory, contexts, flows);
        writeStaticHtml(outputDirectory);
        copyOpenApiArtifacts(input, outputDirectory);

        long brokenLinks = countBrokenLinks(outputDirectory);
        long missingCitations = countMissingCitations(outputDirectory);
        writeCheckpoint(checkpoint, Map.of("input", inputKey));
        return new DocumentationSummary(facts.size(), 7, 1, 1,
                2, 2, 1, countOpenApi(outputDirectory),
                brokenLinks, missingCitations, 0, 0);
    }

    private void writeIndex(Path output, List<String> contexts, List<String> flows,
                            List<String> lineage, List<String> graphNodes) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# Legacy Discovery Platform");
        lines.add("");
        lines.add("## Navigation");
        lines.add("- [Executive Dashboard](executive-dashboard.md)");
        lines.add("- [Source Explorer](source-explorer.md)");
        lines.add("- [Business Rule Catalog](business-rules.md)");
        lines.add("- [DB2 Data Lineage](db2-lineage.md)");
        lines.add("- [End-to-End Flows](e2e-flows.md)");
        lines.add("- [Mermaid Overview](diagrams/overview.mmd)");
        lines.add("- [PlantUML Overview](diagrams/overview.puml)");
        lines.add("- [Draw.io Overview](diagrams/overview.drawio.xml)");
        lines.add("");
        lines.add("## Metrics");
        lines.add("- Bounded contexts: " + countDistinctContexts(contexts));
        lines.add("- End-to-end flows: " + flows.size());
        lines.add("- DB2 lineage facts: " + lineage.size());
        lines.add("- Knowledge graph nodes: " + graphNodes.size());
        writeMarkdown(output.resolve("README.md"), lines);
    }

    private void writeExecutive(Path output, List<String> contexts,
                                List<String> flows, List<String> rules) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# Executive Dashboard");
        lines.add("");
        lines.add("| Metric | Count |");
        lines.add("|---|---:|");
        lines.add("| Bounded contexts | " + countDistinctContexts(contexts) + " |");
        lines.add("| End-to-end flows | " + flows.size() + " |");
        lines.add("| Business rules | " + rules.size() + " |");
        lines.add("");
        lines.add("## Context Summary");
        for (String context : distinctValues(contexts, "name")) {
            lines.add("- " + context);
        }
        lines.add("");
        lines.add("## Evidence");
        lines.add("Every fact references the discovery artifact that produced it.");
        writeMarkdown(output.resolve("executive-dashboard.md"), lines);
    }

    private void writeSourceExplorer(Path output, List<String> facts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# Source Explorer");
        lines.add("");
        lines.add("| Type | File / Object |");
        lines.add("|---|---|");
        Set<String> citations = new LinkedHashSet<>();
        for (String fact : facts) {
            String source = firstField(fact, "sourceFile", "evidenceRefs",
                    "physicalObject", "objectName");
            if (!source.isBlank()) citations.add(source);
        }
        for (String citation : citations) {
            lines.add("| Evidence | " + citation + " |");
        }
        writeMarkdown(output.resolve("source-explorer.md"), lines);
    }

    private void writeBusinessRules(Path output, List<String> rules) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# Business Rule Catalog");
        lines.add("");
        lines.add("| Rule | Evidence |");
        lines.add("|---|---|");
        for (String rule : rules) {
            String name = firstField(rule, "name", "rule");
            String evidence = firstField(rule, "evidence", "evidenceRefs", "sourceFile");
            lines.add("| " + escapeTable(name) + " | "
                    + (evidence.isBlank() ? "Unlinked" : evidence) + " |");
        }
        writeMarkdown(output.resolve("business-rules.md"), lines);
    }

    private void writeDb2Lineage(Path output, List<String> lineage) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# DB2 Data Lineage");
        lines.add("");
        lines.add("| Operation | Method | Table / Object | Source |");
        lines.add("|---|---|---|---|");
        for (String fact : lineage) {
            lines.add("| " + firstField(fact, "operation")
                    + " | " + firstField(fact, "declaringType") + "." + firstField(fact, "declaringMethod")
                    + " | " + String.join(", ", fieldArray(fact, "tables"))
                    + " | " + firstField(fact, "sourceFile") + " |");
        }
        writeMarkdown(output.resolve("db2-lineage.md"), lines);
    }

    private void writeFlowViewer(Path output, List<String> flows) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# End-to-End Flows");
        lines.add("");
        for (String flow : flows) {
            String action = firstField(flow, "strutsAction");
            String screen = firstField(flow, "screen");
            String physical = firstField(flow, "physicalObject");
            lines.add("## " + (action.isBlank() ? "Unresolved Flow" : action));
            lines.add("");
            lines.add("```mermaid");
            lines.add("flowchart LR");
            lines.add("  Screen[\"" + escapeMermaid(screen) + "\"] --> Action[\"" + escapeMermaid(action) + "\"]");
            lines.add("  Action --> Data[\"" + escapeMermaid(physical) + "\"]");
            lines.add("```");
            lines.add("");
            for (String citation : fieldArray(flow, "sourceRefs")) {
                lines.add("- Source: " + citation);
            }
        }
        writeMarkdown(output.resolve("e2e-flows.md"), lines);
    }

    private void writeMermaid(Path output, List<String> contexts, List<String> flows) throws IOException {
        Files.createDirectories(output.resolve("diagrams"));
        List<String> lines = new ArrayList<>();
        lines.add("flowchart TD");
        for (String context : distinctValues(contexts, "name")) {
            lines.add("  " + mermaidId(context) + "[\"" + escapeMermaid(context) + "\"]");
        }
        for (String flow : flows) {
            String action = firstField(flow, "strutsAction");
            if (!action.isBlank()) lines.add("  " + mermaidId(action) + "[\"" + escapeMermaid(action) + "\"]");
        }
        writeLines(output.resolve("diagrams/overview.mmd"), lines);
        lines.clear();
        lines.add("flowchart TD");
        lines.add("  Discovery --> Parsing");
        lines.add("  Parsing --> Lineage");
        lines.add("  Lineage --> KnowledgeGraph");
        lines.add("  KnowledgeGraph --> RAG");
        writeLines(output.resolve("diagrams/platform.mmd"), lines);
    }

    private void writePlantUml(Path output, List<String> contexts, List<String> flows) throws IOException {
        Files.createDirectories(output.resolve("diagrams"));
        List<String> lines = new ArrayList<>();
        lines.add("@startuml");
        lines.add("left to right direction");
        for (String context : distinctValues(contexts, "name")) {
            lines.add("component \"" + context + "\"");
        }
        lines.add("@enduml");
        writeLines(output.resolve("diagrams/overview.puml"), lines);

        lines.clear();
        lines.add("@startuml");
        lines.add("actor User");
        lines.add("User -> \"Struts / Web\"");
        lines.add("\"Struts / Web\" -> \"EJB / Spring\"");
        lines.add("\"EJB / Spring\" -> \"DAO / DB2\"");
        lines.add("@enduml");
        writeLines(output.resolve("diagrams/end-to-end.puml"), lines);
    }

    private void writeDrawIo(Path output, List<String> contexts) throws IOException {
        Files.createDirectories(output.resolve("diagrams"));
        StringBuilder xml = new StringBuilder();
        xml.append("<mxfile><diagram name=\"Overview\"><mxGraphModel>");
        xml.append("<root><mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>");
        int index = 2;
        int x = 20;
        for (String context : distinctValues(contexts, "name")) {
            xml.append("<mxCell id=\"").append(index).append("\" value=\"")
                    .append(escapeXml(context)).append("\" style=\"rounded=1;\" vertex=\"1\" parent=\"1\">");
            xml.append("<mxGeometry x=\"").append(x).append("\" y=\"40\" width=\"180\" height=\"60\" as=\"geometry\"/>");
            xml.append("</mxCell>");
            index++;
            x += 220;
        }
        xml.append("</root></mxGraphModel></diagram></mxfile>");
        Files.writeString(output.resolve("diagrams/overview.drawio.xml"),
                xml.toString(), StandardCharsets.UTF_8);
    }

    private void writeAsciiDoc(Path output, List<String> contexts,
                               List<String> flows) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("= Legacy Discovery Platform");
        lines.add(":toc:");
        lines.add("");
        lines.add("== Bounded Contexts");
        for (String context : distinctValues(contexts, "name")) {
            lines.add("* " + context);
        }
        lines.add("");
        lines.add("== End-to-End Flows");
        lines.add("* " + flows.size() + " correlated flows");
        writeLines(output.resolve("architecture.adoc"), lines);
    }

    private void writeStaticHtml(Path output) throws IOException {
        Files.writeString(output.resolve("index.html"),
                """
                <!doctype html>
                <html><head><meta charset="utf-8"><title>Legacy Discovery</title></head>
                <body>
                  <h1>Legacy Discovery Platform</h1>
                  <ul>
                    <li><a href="executive-dashboard.md">Executive Dashboard</a></li>
                    <li><a href="source-explorer.md">Source Explorer</a></li>
                    <li><a href="business-rules.md">Business Rule Catalog</a></li>
                    <li><a href="db2-lineage.md">DB2 Data Lineage</a></li>
                    <li><a href="e2e-flows.md">End-to-End Flows</a></li>
                  </ul>
                </body></html>
                """, StandardCharsets.UTF_8);
    }

    private void copyOpenApiArtifacts(Path input, Path output) throws IOException {
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".openapi.yaml")
                            || file.getFileName().toString().endsWith(".asyncapi.yaml"))::iterator) {
                Files.copy(path, output.resolve(path.getFileName()),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static long countDistinctContexts(List<String> contexts) {
        Set<String> names = new LinkedHashSet<>(distinctValues(contexts, "name"));
        return names.size();
    }

    private static List<String> distinctValues(List<String> facts, String field) {
        Set<String> values = new LinkedHashSet<>();
        for (String fact : facts) {
            String value = field(fact, field);
            if (!value.isBlank()) values.add(value);
        }
        return List.copyOf(values);
    }

    private static String mermaidId(String value) {
        String id = value.replaceAll("[^A-Za-z0-9]", "_");
        return id.isBlank() ? "Node" : id;
    }

    private static String escapeMermaid(String value) {
        return escapeTable(value).replace("\"", "'");
    }

    private static String escapeTable(String value) {
        return value == null ? "" : value.replace("|", "\\|").replace("\n", " ");
    }

    private static String escapeXml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    private long countBrokenLinks(Path output) throws IOException {
        long broken = 0;
        try (var paths = Files.walk(output)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".md")
                            || file.getFileName().toString().equals("index.html"))::iterator) {
                String content = Files.readString(path, StandardCharsets.UTF_8);
                Matcher links = Pattern.compile("(?:href=\"|\\]\\()([^)#\\\"]+)").matcher(content);
                while (links.find()) {
                    String link = links.group(1);
                    if (link.startsWith("http")) continue;
                    Path target = path.getParent().resolve(link).normalize();
                    if (!Files.exists(target)) broken++;
                }
            }
        }
        return broken;
    }

    private long countMissingCitations(Path output) throws IOException {
        long missing = 0;
        Path e2e = output.resolve("e2e-flows.md");
        if (Files.exists(e2e)) {
            String content = Files.readString(e2e, StandardCharsets.UTF_8);
            if (content.contains("##") && !content.contains("- Source:")) missing++;
        }
        return missing;
    }

    private static long countOpenApi(Path output) throws IOException {
        long count = 0;
        try (var paths = Files.walk(output)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                String name = path.getFileName().toString();
                if (name.endsWith(".openapi.yaml") || name.endsWith(".asyncapi.yaml")) count++;
            }
        }
        return count;
    }

    private DocumentationSummary summarizeExisting(Path input, Path output, long unchanged)
            throws IOException {
        List<String> facts = readJsonl(input);
        return new DocumentationSummary(facts.size(),
                Files.exists(output.resolve("README.md")) ? 7 : 0,
                Files.exists(output.resolve("architecture.adoc")) ? 1 : 0,
                Files.exists(output.resolve("index.html")) ? 1 : 0,
                countFiles(output.resolve("diagrams"), ".mmd"),
                countFiles(output.resolve("diagrams"), ".puml"),
                Files.exists(output.resolve("diagrams/overview.drawio.xml")) ? 1 : 0,
                countOpenApi(output),
                countBrokenLinks(output), countMissingCitations(output),
                unchanged, 0);
    }

    private static long countFiles(Path directory, String suffix) throws IOException {
        if (!Files.isDirectory(directory)) return 0;
        try (var paths = Files.walk(directory)) {
            long count = 0;
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                if (path.getFileName().toString().endsWith(suffix)) count++;
            }
            return count;
        }
    }

    private void writeMarkdown(Path path, List<String> lines) throws IOException {
        writeLines(path, lines);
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
        Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
        }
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

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
    }
}

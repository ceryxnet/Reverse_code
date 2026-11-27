package com.enterprise.discovery.parser.java.db2;

import com.enterprise.discovery.common.checkpoint.Sha256;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Db2SqlPlParser {
    private static final int BATCH_SIZE = 500;

    public Db2DiscoverySummary parseBatch(List<Path> sources, Path sourceRoot,
                                          Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long ddlFiles = 0;
        long sqlFiles = 0;
        long tables = 0;
        long views = 0;
        long aliases = 0;
        long triggers = 0;
        long procedures = 0;
        long functions = 0;
        long indexes = 0;
        long parseFailures = 0;

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sources.size());
                List<Path> batch = new ArrayList<>(sources.subList(start, end));
                for (Path source : batch) {
                    String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                    String sha256 = Sha256.hash(source);
                    String lowerName = source.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (lowerName.endsWith(".ddl")) ddlFiles++;
                    else sqlFiles++;
                    try {
                        String sql = Files.readString(source, StandardCharsets.UTF_8);
                        for (Db2ObjectArtifact object : parseObjects(sql, relative, sha256)) {
                            switch (object.kind()) {
                                case "TABLE" -> tables++;
                                case "VIEW" -> views++;
                                case "ALIAS" -> aliases++;
                                case "TRIGGER" -> triggers++;
                                case "PROCEDURE" -> procedures++;
                                case "FUNCTION" -> functions++;
                                case "INDEX" -> indexes++;
                                default -> { }
                            }
                            writer.write(toJson(object));
                            writer.newLine();
                        }
                    } catch (IOException exception) {
                        parseFailures++;
                        writer.write("{\"kind\":\"DB2_PARSE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                        writer.newLine();
                    }
                }
                batch.clear();
                System.gc();
            }
        }
        return new Db2DiscoverySummary(ddlFiles, sqlFiles, tables, views, aliases,
                triggers, procedures, functions, indexes, parseFailures);
    }

    public List<Db2ObjectArtifact> parseObjects(String sql, String sourceFile,
                                                String sha256) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        objects.addAll(parseTables(sql, sourceFile, sha256));
        objects.addAll(parseViews(sql, sourceFile, sha256));
        objects.addAll(parseAliases(sql, sourceFile, sha256));
        objects.addAll(parseTriggers(sql, sourceFile, sha256));
        objects.addAll(parseIndexes(sql, sourceFile, sha256));
        objects.addAll(parseRoutines(sql, sourceFile, sha256, "PROCEDURE"));
        objects.addAll(parseRoutines(sql, sourceFile, sha256, "FUNCTION"));
        return objects;
    }

    private List<Db2ObjectArtifact> parseTables(String sql, String sourceFile,
                                                String sha256) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+TABLE\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?\\s*\\((.*?)\\)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            objects.add(new Db2ObjectArtifact(sourceFile, "TABLE", schema, name,
                    matcher.group(), parseColumns(matcher.group(3)),
                    extractReferences(matcher.group(3)), sha256));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseViews(String sql, String sourceFile,
                                               String sha256) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?VIEW\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?\\s+(?:AS\\s+)?(SELECT.*?)(?:;|$)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            String definition = matcher.group(3).trim();
            objects.add(new Db2ObjectArtifact(sourceFile, "VIEW", schema, name,
                    definition, List.of(), extractReferences(definition), sha256));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseAliases(String sql, String sourceFile,
                                                 String sha256) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+ALIAS\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?\\s+FOR\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String base = (matcher.group(3) == null ? "" : matcher.group(3) + ".")
                    + matcher.group(4);
            objects.add(new Db2ObjectArtifact(sourceFile, "ALIAS",
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), base, List.of(), List.of(base), sha256));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseTriggers(String sql, String sourceFile,
                                                  String sha256) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?TRIGGER\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?(.*?)(?:END\\s*;|;)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            objects.add(new Db2ObjectArtifact(sourceFile, "TRIGGER",
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), matcher.group(),
                    List.of(), extractReferences(matcher.group()), sha256));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseIndexes(String sql, String sourceFile,
                                                 String sha256) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(UNIQUE\\s+)?INDEX\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?\\s+ON\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String table = (matcher.group(4) == null ? "" : matcher.group(4) + ".")
                    + matcher.group(5);
            objects.add(new Db2ObjectArtifact(sourceFile, "INDEX",
                    matcher.group(2) == null ? "" : matcher.group(2),
                    matcher.group(3), "UNIQUE=" + (matcher.group(1) != null),
                    List.of(), List.of(table), sha256));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseRoutines(String sql, String sourceFile,
                                                   String sha256, String kind) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?" + kind
                        + "\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?(.*?)\\bEND\\b",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(sql);
        while (matcher.find()) {
            objects.add(new Db2ObjectArtifact(sourceFile, kind,
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), matcher.group(),
                    List.of(), extractReferences(matcher.group()), sha256));
        }
        return objects;
    }

    private List<Db2ColumnArtifact> parseColumns(String body) {
        List<Db2ColumnArtifact> columns = new ArrayList<>();
        for (String segment : body.split(",")) {
            String trimmed = segment.trim();
            if (trimmed.isEmpty()
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("CONSTRAINT")
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("PRIMARY ")
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("FOREIGN ")
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("UNIQUE")) continue;
            Matcher matcher = Pattern.compile(
                    "^\"?([\\w$#]+)\"?\\s+([A-Z][A-Z0-9_]*(?:\\([^)]*\\))?)?(.*)$",
                    Pattern.CASE_INSENSITIVE).matcher(trimmed);
            if (!matcher.find()) continue;
            String suffix = matcher.group(3).toUpperCase(Locale.ROOT);
            Matcher defaultValue = Pattern.compile(
                    "(?i)\\bDEFAULT\\s+([^\\s]+)").matcher(trimmed);
            columns.add(new Db2ColumnArtifact(
                    matcher.group(1),
                    matcher.group(2) == null ? "" : matcher.group(2),
                    !suffix.contains("NOT NULL"),
                    suffix.contains("PRIMARY KEY"),
                    defaultValue.find() ? defaultValue.group(1) : ""));
        }
        return columns;
    }

    private List<String> extractReferences(String sql) {
        Set<String> references = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN|UPDATE|INTO|TABLE)\\s+(?:ONLY\\s+)?(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?")
                .matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            references.add((schema.isBlank() ? "" : schema + ".") + name);
        }
        return List.copyOf(references);
    }

    private static String toJson(Db2ObjectArtifact object) {
        StringBuilder json = new StringBuilder();
        json.append("{\"kind\":\"DB2_OBJECT\",\"sourceFile\":\"").append(escape(object.sourceFile()))
                .append("\",\"objectKind\":\"").append(escape(object.kind()))
                .append("\",\"schemaName\":\"").append(escape(object.schemaName()))
                .append("\",\"objectName\":\"").append(escape(object.objectName()))
                .append("\",\"definition\":\"").append(escape(object.definition()))
                .append("\",\"sha256\":\"").append(escape(object.sha256()))
                .append("\",\"references\":").append(toJsonArray(object.references()))
                .append(",\"columns\":[");
        List<String> columns = object.columns().stream().map(column ->
                "{\"name\":\"" + escape(column.name())
                        + "\",\"type\":\"" + escape(column.type())
                        + "\",\"nullable\":" + column.nullable()
                        + ",\"primaryKey\":" + column.primaryKey()
                        + ",\"defaultValue\":\"" + escape(column.defaultValue()) + "\"}")
                .toList();
        json.append(String.join(",", columns)).append("]}");
        return json.toString();
    }

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(Db2SqlPlParser::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}

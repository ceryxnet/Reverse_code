package com.enterprise.discovery.db2.offline;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.enterprise.discovery.db2.model.Db2ColumnArtifact;
import com.enterprise.discovery.db2.model.Db2DiscoverySummary;
import com.enterprise.discovery.db2.model.Db2ObjectArtifact;
import com.enterprise.discovery.db2.model.Db2ParameterArtifact;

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

public final class Db2DdlDiscoveryService {
    private static final int BATCH_SIZE = 500;

    public Db2DiscoverySummary discover(Path root, Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        List<Path> sources;
        try (var paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.endsWith(".ddl") || name.endsWith(".sql")
                                || name.endsWith(".db2") || name.endsWith(".sqlpl");
                    })
                    .filter(path -> !isExcluded(root, path))
                    .limit(500000)
                    .toList();
        }
        Totals totals = new Totals();
        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                List<Path> batch = new ArrayList<>(sources.subList(start,
                        Math.min(start + BATCH_SIZE, sources.size())));
                for (Path source : batch) {
                    String relative = root.relativize(source).toString().replace('\\', '/');
                    String sha = Sha256.hash(source);
                    String name = source.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (name.endsWith(".ddl")) totals.ddlFiles++;
                    else totals.sqlFiles++;
                    try {
                        String sql = Files.readString(source, StandardCharsets.UTF_8);
                        for (Db2ObjectArtifact object : parseObjects(sql, relative, sha)) {
                            switch (object.kind()) {
                                case "TABLE" -> totals.tables++;
                                case "VIEW" -> totals.views++;
                                case "ALIAS" -> totals.aliases++;
                                case "TRIGGER" -> totals.triggers++;
                                case "PROCEDURE" -> totals.procedures++;
                                case "FUNCTION" -> totals.functions++;
                                case "INDEX" -> totals.indexes++;
                                default -> { }
                            }
                            totals.columns += object.columns().size();
                            totals.foreignKeys += object.columns().stream()
                                    .filter(Db2ColumnArtifact::foreignKey).count();
                            writer.write(toJson(object));
                            writer.newLine();
                        }
                    } catch (IOException exception) {
                        totals.parseFailures++;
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
        return new Db2DiscoverySummary("OFFLINE_DDL", totals.ddlFiles, totals.sqlFiles,
                totals.tables, totals.columns, totals.foreignKeys, totals.views,
                totals.aliases, totals.triggers, totals.procedures, totals.functions,
                totals.indexes, totals.packages, totals.parseFailures);
    }

    public List<Db2ObjectArtifact> parseObjects(String sql, String sourceFile,
                                                String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        objects.addAll(parseTables(sql, sourceFile, sha));
        objects.addAll(parseAlterForeignKeys(sql, sourceFile, sha));
        objects.addAll(parseViews(sql, sourceFile, sha));
        objects.addAll(parseAliases(sql, sourceFile, sha));
        objects.addAll(parseTriggers(sql, sourceFile, sha));
        objects.addAll(parseIndexes(sql, sourceFile, sha));
        objects.addAll(parseRoutines(sql, sourceFile, sha, "PROCEDURE"));
        objects.addAll(parseRoutines(sql, sourceFile, sha, "FUNCTION"));
        return objects;
    }

    private List<Db2ObjectArtifact> parseTables(String sql, String sourceFile,
                                                String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+TABLE\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?\\s*\\((.*?)\\)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            String body = matcher.group(3);
            objects.add(new Db2ObjectArtifact("TABLE", schema, name, sourceFile,
                    matcher.group(), parseColumns(body),
                    List.copyOf(extractReferences(body)),
                    List.of(), sha));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseAlterForeignKeys(String sql, String sourceFile,
                                                          String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)ALTER\\s+TABLE\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?"
                        + "\\s+ADD\\s+(?:CONSTRAINT\\s+\"?[\\w$#]+\"?\\s+)?"
                        + "FOREIGN\\s+KEY\\s*\\(([^)]+)\\)\\s+"
                        + "REFERENCES\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?"
                        + "\\s*\\(([^)]+)\\)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String table = matcher.group(2);
            String refSchema = matcher.group(4) == null ? "" : matcher.group(4);
            String refTable = matcher.group(5);
            String localColumns = matcher.group(3);
            String refColumns = matcher.group(6);
            objects.add(new Db2ObjectArtifact("FOREIGN_KEY",
                    schema, table, sourceFile,
                    matcher.group(),
                    parseForeignKeyColumns(localColumns, refSchema, refTable, refColumns),
                    List.of((refSchema.isBlank() ? "" : refSchema + ".")
                            + refTable), List.of(), sha));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseViews(String sql, String sourceFile,
                                               String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?VIEW\\s+"
                        + "(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?"
                        + "\\s+(?:AS\\s+)?(SELECT.*?)(?:;|$)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            objects.add(new Db2ObjectArtifact("VIEW",
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), sourceFile, matcher.group(3).trim(),
                    List.of(), List.copyOf(extractReferences(matcher.group(3))),
                    List.of(), sha));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseAliases(String sql, String sourceFile,
                                                 String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+ALIAS\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?"
                        + "\\s+FOR\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String base = (matcher.group(3) == null ? "" : matcher.group(3) + ".")
                    + matcher.group(4);
            objects.add(new Db2ObjectArtifact("ALIAS",
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), sourceFile, base,
                    List.of(), List.of(base), List.of(), sha));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseTriggers(String sql, String sourceFile,
                                                  String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?TRIGGER\\s+"
                        + "(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?(.*?)"
                        + "(?:END\\s*;|END)",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            objects.add(new Db2ObjectArtifact("TRIGGER",
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), sourceFile, matcher.group(),
                    List.of(), List.copyOf(extractReferences(matcher.group())),
                    List.of(), sha));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseIndexes(String sql, String sourceFile,
                                                 String sha) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(UNIQUE\\s+)?INDEX\\s+"
                        + "(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?"
                        + "\\s+ON\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String table = (matcher.group(4) == null ? "" : matcher.group(4) + ".")
                    + matcher.group(5);
            objects.add(new Db2ObjectArtifact("INDEX",
                    matcher.group(2) == null ? "" : matcher.group(2),
                    matcher.group(3), sourceFile,
                    "UNIQUE=" + (matcher.group(1) != null),
                    List.of(), List.of(table), List.of(), sha));
        }
        return objects;
    }

    private List<Db2ObjectArtifact> parseRoutines(String sql, String sourceFile,
                                                   String sha, String kind) {
        List<Db2ObjectArtifact> objects = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?" + kind
                        + "\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?"
                        + "(.*?)\\bEND\\b",
                Pattern.CASE_INSENSITIVE).matcher(sql);
        while (matcher.find()) {
            String body = matcher.group();
            objects.add(new Db2ObjectArtifact(kind,
                    matcher.group(1) == null ? "" : matcher.group(1),
                    matcher.group(2), sourceFile, body,
                    List.of(), List.copyOf(extractReferences(body)),
                    parseRoutineParameters(body), sha));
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
                    false, "", "",
                    defaultValue.find() ? defaultValue.group(1) : ""));
        }
        return columns;
    }

    private List<Db2ColumnArtifact> parseForeignKeyColumns(String localColumns,
                                                           String refSchema,
                                                           String refTable,
                                                           String refColumns) {
        List<Db2ColumnArtifact> columns = new ArrayList<>();
        String[] local = localColumns.split(",");
        String[] referenced = refColumns.split(",");
        for (int index = 0; index < local.length; index++) {
            String localName = local[index].trim();
            String refName = index < referenced.length
                    ? referenced[index].trim() : "";
            columns.add(new Db2ColumnArtifact(
                    localName, "", true, false, true,
                    (refSchema.isBlank() ? "" : refSchema + ".") + refTable,
                    refName, ""));
        }
        return columns;
    }

    private List<String> splitTopLevelParameters(String parameterText) {
        List<String> segments = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < parameterText.length(); i++) {
            char current = parameterText.charAt(i);
            if (current == '(') depth++;
            if (current == ')' && depth > 0) depth--;
            if (current == ',' && depth == 0) {
                segments.add(parameterText.substring(start, i).trim());
                start = i + 1;
            }
        }
        if (start < parameterText.length()) {
            segments.add(parameterText.substring(start).trim());
        }
        return segments;
    }

    private List<Db2ParameterArtifact> parseRoutineParameters(String body) {
        List<Db2ParameterArtifact> parameters = new ArrayList<>();
        Matcher header = Pattern.compile(
                "(?is)\\b(?:PROCEDURE|FUNCTION)\\b",
                Pattern.CASE_INSENSITIVE).matcher(body);
        if (!header.find()) return parameters;
        int open = body.indexOf('(', header.end());
        if (open < 0) return parameters;
        int depth = 0;
        int close = -1;
        for (int i = open; i < body.length(); i++) {
            char current = body.charAt(i);
            if (current == '(') depth++;
            if (current == ')' && --depth == 0) {
                close = i;
                break;
            }
        }
        if (close < 0) return parameters;
        String parameterText = body.substring(open + 1, close).trim();
        if (parameterText.isEmpty()) return parameters;
        for (String segment : splitTopLevelParameters(parameterText)) {
            String[] parts = segment.trim().split("\\s+");
            if (parts.length < 2) continue;
            String upperFirst = parts[0].toUpperCase(Locale.ROOT);
            boolean directed = List.of("IN", "OUT", "INOUT").contains(upperFirst);
            String direction = directed ? upperFirst : "IN";
            String name = directed ? parts[1] : parts[0];
            int typeStart = directed ? 2 : 1;
            String type = typeStart < parts.length
                    ? String.join(" ", java.util.Arrays.copyOfRange(parts, typeStart, parts.length))
                    : "";
            parameters.add(new Db2ParameterArtifact(direction, name, type));
        }
        if (parameters.isEmpty()) {
            Matcher direct = Pattern.compile(
                    "(?i)\\b(INOUT|IN|OUT)\\s+([\\w$#]+)\\s+([^,\\)]+)",
                    Pattern.CASE_INSENSITIVE).matcher(parameterText);
            while (direct.find()) {
                parameters.add(new Db2ParameterArtifact(
                        direct.group(1).toUpperCase(Locale.ROOT),
                        direct.group(2),
                        direct.group(3).trim()));
            }
        }
        return parameters;
    }

    private Set<String> extractReferences(String sql) {
        Set<String> references = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN|UPDATE|INTO|TABLE|CALL)\\s+"
                        + "(?:ONLY\\s+)?(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?")
                .matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            references.add((schema.isBlank() ? "" : schema + ".") + name);
        }
        return references;
    }

    private static boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) return true;
        }
        return false;
    }

    private static String toJson(Db2ObjectArtifact object) {
        StringBuilder json = new StringBuilder();
        json.append("{\"kind\":\"DB2_OBJECT\",\"objectKind\":\"")
                .append(escape(object.kind()))
                .append("\",\"schemaName\":\"").append(escape(object.schemaName()))
                .append("\",\"objectName\":\"").append(escape(object.objectName()))
                .append("\",\"sourceFile\":\"").append(escape(object.sourceFile()))
                .append("\",\"definition\":\"").append(escape(object.definition()))
                .append("\",\"sha256\":\"").append(escape(object.sha256()))
                .append("\",\"references\":").append(toJsonArray(object.references()))
                .append(",\"parameters\":").append(toParameterArray(object.parameters()))
                .append(",\"columns\":[");
        List<String> columns = object.columns().stream().map(column ->
                "{\"name\":\"" + escape(column.name())
                        + "\",\"dataType\":\"" + escape(column.dataType())
                        + "\",\"nullable\":" + column.nullable()
                        + ",\"primaryKey\":" + column.primaryKey()
                        + ",\"foreignKey\":" + column.foreignKey()
                        + ",\"referencedTable\":\"" + escape(column.referencedTable())
                        + "\",\"referencedColumn\":\"" + escape(column.referencedColumn())
                        + "\",\"defaultValue\":\"" + escape(column.defaultValue()) + "\"}")
                .toList();
        json.append(String.join(",", columns)).append("]}");
        return json.toString();
    }

    private static String toParameterArray(List<Db2ParameterArtifact> parameters) {
        List<String> values = parameters.stream().map(parameter ->
                "{\"direction\":\"" + escape(parameter.direction())
                        + "\",\"name\":\"" + escape(parameter.name())
                        + "\",\"dataType\":\"" + escape(parameter.dataType()) + "\"}")
                .toList();
        return "[" + String.join(",", values) + "]";
    }

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(Db2DdlDiscoveryService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static final class Totals {
        long ddlFiles;
        long sqlFiles;
        long tables;
        long columns;
        long foreignKeys;
        long views;
        long aliases;
        long triggers;
        long procedures;
        long functions;
        long indexes;
        long packages;
        long parseFailures;
    }
}

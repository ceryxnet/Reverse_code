package com.enterprise.legacy.pipeline.db2;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Db2DiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".db2-discovery-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".db2-facts.jsonl";

    public Db2DiscoverySummary discover(Path sourceRoot, Path outputDirectory) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Source root is not a directory: " + root);
        }
        Files.createDirectories(outputDirectory);

        Path checkpoint = outputDirectory.resolve(root.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(root.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();
        List<String> lines = new ArrayList<>();
        Map<String, List<String>> existingFacts = readExistingFacts(jsonl);
        Totals totals = new Totals();

        try (var walk = Files.walk(root)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> isDb2Text(path))
                    .filter(path -> !path.toAbsolutePath().normalize()
                            .startsWith(outputDirectory.toAbsolutePath().normalize()));

            for (Path path : (Iterable<Path>) files::iterator) {
                String relative = relative(root, path);
                String sha256 = hashFile(path);
                if (sha256.equals(prior.get(relative))) {
                    totals.unchanged++;
                    current.put(relative, sha256);
                    List<String> preserved = existingFacts.getOrDefault(relative, List.of());
                    lines.addAll(preserved);
                    countPreservedKinds(preserved, totals);
                    continue;
                }

                if (lowerName(path).endsWith(".ddl")) totals.ddlFiles++;
                else totals.sqlFiles++;

                try {
                    String content = Files.readString(path, StandardCharsets.UTF_8);
                    List<Db2ObjectFact> objects = parseDb2look(content, relative);
                    for (Db2ObjectFact object : objects) {
                        lines.add("{\"kind\":\"DB2_OBJECT\"," + toJson(object) + "}");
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
                    }
                } catch (IOException exception) {
                    totals.parseFailures++;
                    lines.add("{\"kind\":\"DB2_PARSE_FAILURE\",\"sourceFile\":\""
                            + escape(relative) + "\",\"error\":\""
                            + escape(exception.getClass().getSimpleName() + ": " + exception.getMessage())
                            + "\"}");
                }
                current.put(relative, sha256);
                writeCheckpoint(checkpoint, current);
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, current);
        return new Db2DiscoverySummary(totals.ddlFiles, totals.sqlFiles,
                totals.tables, totals.views, totals.aliases, totals.triggers,
                totals.procedures, totals.functions, totals.indexes,
                totals.unchanged, totals.parseFailures);
    }

    public List<Db2ObjectFact> parseDb2look(String content, String sourceFile) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        objects.addAll(parseTables(content, sourceFile));
        objects.addAll(parseViews(content, sourceFile));
        objects.addAll(parseAliases(content, sourceFile));
        objects.addAll(parseTriggers(content, sourceFile));
        objects.addAll(parseIndexes(content, sourceFile));
        objects.addAll(parseRoutines(content, sourceFile, "PROCEDURE",
                Pattern.compile("(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?PROCEDURE\\s+"
                        + "(?:\\\"?([\\w$#]+)\\\"?\\.)?(?:\\\"?([\\w$#]+)\\\"?)"
                        + "(.*?)\\bEND\\b")));
        objects.addAll(parseRoutines(content, sourceFile, "FUNCTION",
                Pattern.compile("(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?FUNCTION\\s+"
                        + "(?:\\\"?([\\w$#]+)\\\"?\\.)?(?:\\\"?([\\w$#]+)\\\"?)"
                        + "(.*?)\\bEND\\b")));
        return objects;
    }

    private List<Db2ObjectFact> parseTables(String content, String sourceFile) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?is)CREATE\\s+TABLE\\s+(?:\\\"?([\\w$#]+)\\\"?\\.)?"
                        + "(?:\\\"?([\\w$#]+)\\\"?)\\s*\\((.*?)\\)",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            String schema = nullToEmpty(matcher.group(1));
            String name = nullToEmpty(matcher.group(2));
            String body = nullToEmpty(matcher.group(3));
            objects.add(new Db2ObjectFact(sourceFile, "TABLE", schema, name,
                    matcher.group(), parseColumns(body), extractReferences(body)));
        }
        return objects;
    }

    private List<Db2ObjectFact> parseViews(String content, String sourceFile) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:FORCE\\s+)?VIEW\\s+"
                        + "(?:\\\"?([\\w$#]+)\\\"?\\.)?(?:\\\"?([\\w$#]+)\\\"?)"
                        + "\\s+(?:AS\\s+)?(SELECT\\s+.*?)(?:;|$)",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            objects.add(new Db2ObjectFact(sourceFile, "VIEW",
                    nullToEmpty(matcher.group(1)), nullToEmpty(matcher.group(2)),
                    matcher.group(3).trim(), List.of(), extractReferences(matcher.group(3))));
        }
        return objects;
    }

    private List<Db2ObjectFact> parseAliases(String content, String sourceFile) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?is)CREATE\\s+ALIAS\\s+(?:\\\"?([\\w$#]+)\\\"?\\.)?"
                        + "(?:\\\"?([\\w$#]+)\\\"?)\\s+FOR\\s+"
                        + "(?:\\\"?([\\w$#]+)\\\"?\\.)?(?:\\\"?([\\w$#]+)\\\"?)",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            String baseSchema = nullToEmpty(matcher.group(3));
            String baseName = nullToEmpty(matcher.group(4));
            String base = (baseSchema.isBlank() ? "" : baseSchema + ".") + baseName;
            objects.add(new Db2ObjectFact(sourceFile, "ALIAS",
                    nullToEmpty(matcher.group(1)), nullToEmpty(matcher.group(2)),
                    base, List.of(), List.of(base)));
        }
        return objects;
    }

    private List<Db2ObjectFact> parseTriggers(String content, String sourceFile) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?is)CREATE\\s+(?:OR\\s+REPLACE\\s+)?TRIGGER\\s+"
                        + "(?:\\\"?([\\w$#]+)\\\"?\\.)?(?:\\\"?([\\w$#]+)\\\"?)"
                        + "(.*?)(?:END\\s*;|;)",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            objects.add(new Db2ObjectFact(sourceFile, "TRIGGER",
                    nullToEmpty(matcher.group(1)), nullToEmpty(matcher.group(2)),
                    matcher.group(), List.of(), extractReferences(matcher.group())));
        }
        return objects;
    }

    private List<Db2ObjectFact> parseIndexes(String content, String sourceFile) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?is)CREATE\\s+(UNIQUE\\s+)?INDEX\\s+"
                        + "(?:\\\"?([\\w$#]+)\\\"?\\.)?(?:\\\"?([\\w$#]+)\\\"?)"
                        + "\\s+ON\\s+(?:\\\"?([\\w$#]+)\\\"?\\.)?"
                        + "(?:\\\"?([\\w$#]+)\\\"?)",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            String tableSchema = nullToEmpty(matcher.group(4));
            String tableName = nullToEmpty(matcher.group(5));
            String table = (tableSchema.isBlank() ? "" : tableSchema + ".") + tableName;
            objects.add(new Db2ObjectFact(sourceFile, "INDEX",
                    nullToEmpty(matcher.group(2)), nullToEmpty(matcher.group(3)),
                    "UNIQUE=" + (matcher.group(1) != null),
                    List.of(), List.of(table)));
        }
        return objects;
    }

    private List<Db2ObjectFact> parseRoutines(String content, String sourceFile,
                                               String kind, Pattern pattern) {
        List<Db2ObjectFact> objects = new ArrayList<>();
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            objects.add(new Db2ObjectFact(sourceFile, kind,
                    nullToEmpty(matcher.group(1)), nullToEmpty(matcher.group(2)),
                    matcher.group(), List.of(), extractReferences(matcher.group())));
        }
        return objects;
    }

    private List<Db2ColumnFact> parseColumns(String tableBody) {
        List<Db2ColumnFact> columns = new ArrayList<>();
        String[] segments = tableBody.split(",");
        for (String segment : segments) {
            String trimmed = segment.trim();
            if (trimmed.isEmpty()
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("CONSTRAINT")
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("PRIMARY ")
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("FOREIGN ")
                    || trimmed.toUpperCase(Locale.ROOT).startsWith("UNIQUE")) {
                continue;
            }
            Matcher column = Pattern.compile(
                    "^\\\"?([\\w$#]+)\\\"?\\s+([A-Z][A-Z0-9_]*(?:\\([^)]*\\))?)"
                            + "(.*)$", Pattern.CASE_INSENSITIVE)
                    .matcher(trimmed);
            if (column.find()) {
                String suffix = column.group(3).toUpperCase(Locale.ROOT);
                Matcher defaultValue = Pattern.compile(
                        "(?i)\\bDEFAULT\\s+([^\\s]+)").matcher(trimmed);
                columns.add(new Db2ColumnFact(
                        column.group(1),
                        column.group(2),
                        !suffix.contains("NOT NULL"),
                        suffix.contains("PRIMARY KEY"),
                        defaultValue.find() ? defaultValue.group(1) : ""));
            }
        }
        return columns;
    }

    private List<String> extractReferences(String sql) {
        List<String> references = new ArrayList<>();
        Pattern pattern = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN|UPDATE|INTO|TABLE)\\s+"
                        + "(?:ONLY\\s+)?(?:\\\"?([\\w$#]+)\\\"?\\.)?"
                        + "(?:\\\"?([\\w$#]+)\\\"?)");
        Matcher matcher = pattern.matcher(sql);
        while (matcher.find()) {
            String schema = nullToEmpty(matcher.group(1));
            String name = nullToEmpty(matcher.group(2));
            String reference = (schema.isBlank() ? "" : schema + ".") + name;
            if (!reference.isBlank() && !references.contains(reference)) {
                references.add(reference);
            }
        }
        return references;
    }

    private static boolean isDb2Text(Path path) {
        String name = lowerName(path);
        return name.endsWith(".ddl") || name.endsWith(".sql")
                || name.endsWith(".db2") || name.endsWith(".sqlpl");
    }

    private static String lowerName(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT);
    }

    private boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) {
                return true;
            }
        }
        return false;
    }

    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private Map<String, List<String>> readExistingFacts(Path jsonl) throws IOException {
        Map<String, List<String>> facts = new LinkedHashMap<>();
        if (!Files.exists(jsonl)) return facts;
        Pattern sourceFile = Pattern.compile("\"sourceFile\":\"(.*?)\"");
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = sourceFile.matcher(line);
                if (matcher.find()) {
                    facts.computeIfAbsent(matcher.group(1), key -> new ArrayList<>()).add(line);
                }
            }
        }
        return facts;
    }

    private static void countPreservedKinds(List<String> lines, Totals totals) {
        for (String line : lines) {
            if (line.contains("\"kind\":\"TABLE\"")) totals.tables++;
            else if (line.contains("\"kind\":\"VIEW\"")) totals.views++;
            else if (line.contains("\"kind\":\"ALIAS\"")) totals.aliases++;
            else if (line.contains("\"kind\":\"TRIGGER\"")) totals.triggers++;
            else if (line.contains("\"kind\":\"PROCEDURE\"")) totals.procedures++;
            else if (line.contains("\"kind\":\"FUNCTION\"")) totals.functions++;
            else if (line.contains("\"kind\":\"INDEX\"")) totals.indexes++;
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

    private String hashFile(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream input = new DigestInputStream(
                    Files.newInputStream(path), digest)) {
                byte[] buffer = new byte[1024 * 1024];
                while (input.read(buffer) != -1) {
                    // Stream in bounded chunks.
                }
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String toJson(Db2ObjectFact object) {
        return "\"sourceFile\":\"" + escape(object.sourceFile())
                + "\",\"kind\":\"" + escape(object.kind())
                + "\",\"schemaName\":\"" + escape(object.schemaName())
                + "\",\"objectName\":\"" + escape(object.objectName())
                + "\",\"definition\":\"" + escape(object.definition())
                + "\",\"columns\":" + toColumnArray(object.columns())
                + ",\"dependencies\":" + toStringArray(object.dependencies()) + "}";
    }

    private static String toColumnArray(List<Db2ColumnFact> columns) {
        List<String> values = columns.stream().map(column ->
                "{\"name\":\"" + escape(column.name())
                        + "\",\"type\":\"" + escape(column.type())
                        + "\",\"nullable\":" + column.nullable()
                        + ",\"primaryKey\":" + column.primaryKey()
                        + ",\"defaultValue\":\"" + escape(column.defaultValue()) + "\"}")
                .toList();
        return "[" + String.join(",", values) + "]";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(Db2DiscoveryService::escape).toList()) + "\"]";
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
        long ddlFiles;
        long sqlFiles;
        long tables;
        long views;
        long aliases;
        long triggers;
        long procedures;
        long functions;
        long indexes;
        long unchanged;
        long parseFailures;
    }
}

package com.enterprise.legacy.pipeline.lineage;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;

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
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Db2LineageService {
    private static final String CHECKPOINT_SUFFIX = ".db2-lineage-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".db2-lineage.jsonl";
    private static final Set<String> DDL_OPERATIONS = Set.of(
            "SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "CALL", "VALUES");

    public Db2LineageSummary discover(Path sourceRoot, Path outputDirectory) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Source root is not a directory: " + root);
        }
        Files.createDirectories(outputDirectory);
        Path checkpoint = outputDirectory.resolve(root.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(root.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();
        List<String> facts = new ArrayList<>();
        Map<String, List<String>> existingFacts = readExistingFacts(jsonl);
        Totals totals = new Totals();

        try (var walk = Files.walk(root)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> isJava(path) || isSql(path))
                    .filter(path -> !path.toAbsolutePath().normalize()
                            .startsWith(outputDirectory.toAbsolutePath().normalize()));

            for (Path path : (Iterable<Path>) files::iterator) {
                String relative = relative(root, path);
                String sha256 = hashFile(path);
                if (sha256.equals(prior.get(relative))) {
                    totals.unchanged++;
                    current.put(relative, sha256);
                    List<String> preserved = existingFacts.getOrDefault(relative, List.of());
                    facts.addAll(preserved);
                    countPreserved(preserved, totals);
                    continue;
                }

                try {
                    if (isJava(path)) {
                        totals.javaFiles++;
                        for (Db2QueryFact query : parseJava(path, relative)) {
                            totals.queryFacts++;
                            if (query.dynamic()) totals.dynamicQueries++;
                            facts.add("{\"kind\":\"DB2_QUERY\"," + toJson(query) + "}");
                            for (String table : query.tables()) {
                                if (table.isBlank()) totals.unresolvedTables++;
                                else {
                                    totals.crudFacts++;
                                    facts.add("{\"kind\":\"CRUD_LINEAGE\"," + toCrudJson(
                                            query, table) + "}");
                                }
                            }
                            for (String procedure : query.storedProcedures()) {
                                if (procedure.isBlank()) totals.unresolvedProcedures++;
                            }
                        }
                    } else {
                        totals.sqlFiles++;
                        for (Db2QueryFact query : parseSqlFile(path, relative)) {
                            totals.queryFacts++;
                            facts.add("{\"kind\":\"DB2_QUERY\"," + toJson(query) + "}");
                            for (String table : query.tables()) {
                                totals.crudFacts++;
                                facts.add("{\"kind\":\"CRUD_LINEAGE\"," + toCrudJson(query, table) + "}");
                            }
                        }
                    }
                } catch (Exception exception) {
                    totals.parseFailures++;
                    facts.add("{\"kind\":\"DB2_LINEAGE_PARSE_FAILURE\",\"sourceFile\":\""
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
            for (String fact : facts) {
                writer.write(fact);
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, current);
        return new Db2LineageSummary(totals.javaFiles, totals.sqlFiles,
                totals.queryFacts, totals.dynamicQueries, totals.crudFacts,
                totals.unresolvedTables, totals.unresolvedProcedures,
                totals.unchanged, totals.parseFailures);
    }

    public List<Db2QueryFact> parseJava(Path path, String relative) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(path);
        List<Db2QueryFact> queries = new ArrayList<>();
        for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
            String declaringType = method.findAncestor(ClassOrInterfaceDeclaration.class)
                    .flatMap(type -> type.getFullyQualifiedName())
                    .orElse(method.findAncestor(ClassOrInterfaceDeclaration.class)
                            .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));

            for (VariableDeclarator variable : method.findAll(VariableDeclarator.class)) {
                String sql = reconstructStringExpression(variable.getInitializer().orElse(null));
                if (!sql.isBlank() && looksLikeSql(sql)) {
                    queries.add(buildQuery(relative, declaringType, method.getNameAsString(),
                            variable.getBegin().map(position -> position.line).orElse(0),
                            "UNKNOWN", sql, false));
                }
            }

            for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                String called = call.getNameAsString();
                if (!List.of("execute", "executeQuery", "executeUpdate",
                        "prepareStatement", "prepareCall").contains(called)
                        || call.getArguments().isEmpty()) continue;

                String sql = reconstructStringExpression(call.getArgument(0));
                boolean dynamic = call.getArgument(0).isNameExpr()
                        || call.getArgument(0).isBinaryExpr()
                        || call.getArgument(0).findFirst(MethodCallExpr.class).isPresent();
                String jdbcType = switch (called) {
                    case "prepareCall" -> "CallableStatement";
                    case "prepareStatement" -> "PreparedStatement";
                    default -> "Statement";
                };
                if (sql.isBlank()) {
                    sql = call.getArgument(0).toString();
                    dynamic = true;
                }
                queries.add(buildQuery(relative, declaringType, method.getNameAsString(),
                        call.getBegin().map(position -> position.line).orElse(0),
                        jdbcType, sql, dynamic));
            }
        }
        return queries;
    }

    public List<Db2QueryFact> parseSqlFile(Path path, String relative) throws IOException {
        String content = Files.readString(path, StandardCharsets.UTF_8);
        List<Db2QueryFact> queries = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)(SELECT\\b.*?|INSERT\\b.*?|UPDATE\\b.*?|DELETE\\b.*?"
                        + "|MERGE\\b.*?|CALL\\b.*?|VALUES\\b.*?)(?:;|$)")
                .matcher(content);
        while (matcher.find()) {
            queries.add(buildQuery(relative, "", "",
                    lineNumber(content, matcher.start()), "STATIC_SQL",
                    matcher.group(1).trim(), false));
        }
        return queries;
    }

    private Db2QueryFact buildQuery(String sourceFile, String declaringType,
                                    String declaringMethod, int line, String jdbcType,
                                    String sql, boolean dynamic) {
        List<String> tables = extractTables(sql);
        List<String> columns = extractColumns(sql);
        List<String> procedures = extractProcedures(sql);
        List<String> features = extractDb2Features(sql);
        String operation = operation(sql);
        return new Db2QueryFact(sourceFile, declaringType, declaringMethod, line,
                jdbcType, operation, normalizeSql(sql), dynamic,
                tables, columns, procedures, features);
    }

    private static String reconstructStringExpression(com.github.javaparser.ast.expr.Expression expression) {
        if (expression == null) return "";
        if (expression.isStringLiteralExpr()) {
            return expression.asStringLiteralExpr().getValue();
        }
        if (expression.isBinaryExpr()) {
            BinaryExpr binary = expression.asBinaryExpr();
            if (binary.getOperator() == BinaryExpr.Operator.PLUS) {
                return reconstructStringExpression(binary.getLeft())
                        + reconstructStringExpression(binary.getRight())
                        + (binary.getLeft().isStringLiteralExpr()
                        || binary.getRight().isStringLiteralExpr() ? "" : "");
            }
        }
        if (expression.isMethodCallExpr()) {
            MethodCallExpr call = expression.asMethodCallExpr();
            if ("toString".equals(call.getNameAsString())) return "?";
            return call.toString();
        }
        if (expression.isNameExpr()) return "?" + expression.toString();
        return expression.toString();
    }

    private static boolean looksLikeSql(String sql) {
        String normalized = sql.trim().toUpperCase(Locale.ROOT);
        return DDL_OPERATIONS.stream().anyMatch(operation ->
                normalized.startsWith(operation));
    }

    private static String operation(String sql) {
        String normalized = sql.trim().toUpperCase(Locale.ROOT);
        for (String operation : DDL_OPERATIONS) {
            if (normalized.startsWith(operation)
                    || normalized.matches("^\\s*" + operation + "\\b.*")) {
                return operation;
            }
        }
        return "UNKNOWN";
    }

    private static List<String> extractTables(String sql) {
        List<String> tables = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN|UPDATE|INTO|MERGE\\s+INTO|TABLE)\\s+"
                        + "(?:ONLY\\s+)?(?:\\\"?([\\w$#]+)\\\"?\\.)?"
                        + "(?:\\\"?([\\w$#]+)\\\"?)")
                .matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2) == null ? "" : matcher.group(2);
            if (!name.isBlank()) {
                String table = (schema.isBlank() ? "" : schema + ".") + name;
                if (!tables.contains(table)) tables.add(table);
            }
        }
        return tables;
    }

    private static List<String> extractColumns(String sql) {
        List<String> columns = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:SELECT|SET)\\s+(.+?)(?:\\s+FROM\\b|\\s+WHERE\\b|$)")
                .matcher(sql);
        while (matcher.find()) {
            for (String column : matcher.group(1).split(",")) {
                String normalized = column.trim()
                        .replaceAll("(?i)^DISTINCT\\s+", "")
                        .replaceAll("\\s+AS\\s+.*$", "");
                if (!normalized.isBlank() && !normalized.equals("*")
                        && !normalized.matches("(?i)^COUNT\\s*\\(")
                        && !columns.contains(normalized)) {
                    columns.add(normalized);
                }
            }
        }
        return columns;
    }

    private static List<String> extractProcedures(String sql) {
        List<String> procedures = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)^\\s*CALL\\s+(?:\\\"?([\\w$#]+)\\\"?\\.)?"
                        + "(?:\\\"?([\\w$#]+)\\\"?)")
                .matcher(sql);
        if (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2) == null ? "" : matcher.group(2);
            procedures.add((schema.isBlank() ? "" : schema + ".") + name);
        }
        return procedures;
    }

    private static List<String> extractDb2Features(String sql) {
        List<String> features = new ArrayList<>();
        String upper = sql.toUpperCase(Locale.ROOT);
        if (upper.contains(" WITH UR")) features.add("WITH UR");
        if (upper.matches("(?s).*\\bFETCH\\s+FIRST\\s+\\d+\\s+ROWS\\s+ONLY.*"))
            features.add("FETCH FIRST N ROWS ONLY");
        if (upper.matches("(?s).*\\bMERGE\\b.*")) features.add("MERGE");
        if (upper.matches("(?s).*^\\s*VALUES\\b.*")) features.add("VALUES");
        if (upper.matches("(?is).*^\\s*CALL\\s+.*")) features.add("CALL");
        return features;
    }

    private static String normalizeSql(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private static int lineNumber(String content, int offset) {
        int line = 1;
        for (int index = 0; index < offset; index++) {
            if (content.charAt(index) == '\n') line++;
        }
        return line;
    }

    private static boolean isJava(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".java");
    }

    private static boolean isSql(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".sql") || name.endsWith(".db2") || name.endsWith(".sqlpl");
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

    private static void countPreserved(List<String> lines, Totals totals) {
        for (String line : lines) {
            if (line.contains("\"kind\":\"DB2_QUERY\"")) totals.queryFacts++;
            if (line.contains("\"kind\":\"CRUD_LINEAGE\"")) totals.crudFacts++;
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

    private static String toJson(Db2QueryFact query) {
        return "\"sourceFile\":\"" + escape(query.sourceFile())
                + "\",\"declaringType\":\"" + escape(query.declaringType())
                + "\",\"declaringMethod\":\"" + escape(query.declaringMethod())
                + "\",\"line\":" + query.line()
                + ",\"jdbcType\":\"" + escape(query.jdbcType())
                + "\",\"operation\":\"" + escape(query.operation())
                + "\",\"sql\":\"" + escape(query.sql())
                + "\",\"dynamic\":" + query.dynamic()
                + ",\"tables\":" + toStringArray(query.tables())
                + ",\"columns\":" + toStringArray(query.columns())
                + ",\"storedProcedures\":" + toStringArray(query.storedProcedures())
                + ",\"db2Features\":" + toStringArray(query.db2Features()) + "}";
    }

    private static String toCrudJson(Db2QueryFact query, String table) {
        return "\"javaClass\":\"" + escape(query.declaringType())
                + "\",\"javaMethod\":\"" + escape(query.declaringMethod())
                + "\",\"jdbcType\":\"" + escape(query.jdbcType())
                + "\",\"operation\":\"" + escape(query.operation())
                + "\",\"table\":\"" + escape(table)
                + "\",\"sql\":\"" + escape(query.sql()) + "\"}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(Db2LineageService::escape).toList()) + "\"]";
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
        long javaFiles;
        long sqlFiles;
        long queryFacts;
        long dynamicQueries;
        long crudFacts;
        long unresolvedTables;
        long unresolvedProcedures;
        long unchanged;
        long parseFailures;
    }
}

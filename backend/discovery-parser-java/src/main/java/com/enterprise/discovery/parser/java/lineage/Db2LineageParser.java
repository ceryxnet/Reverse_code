package com.enterprise.discovery.parser.java.lineage;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Db2LineageParser {
    private static final int BATCH_SIZE = 500;

    public Db2LineageSummary parseBatch(List<Path> sources, Path sourceRoot,
                                        Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long javaFiles = 0;
        long sqlFiles = 0;
        long queryFacts = 0;
        long dynamicQueries = 0;
        long crudFacts = 0;
        long unresolvedTables = 0;
        long unresolvedProcedures = 0;
        long parseFailures = 0;

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sources.size());
                List<Path> batch = new ArrayList<>(sources.subList(start, end));
                for (Path source : batch) {
                    String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                    String fileSha = Sha256.hash(source);
                    try {
                        if (source.getFileName().toString().toLowerCase().endsWith(".java")) {
                            javaFiles++;
                            for (Db2QueryArtifact query : parseJava(source, relative, fileSha)) {
                                queryFacts++;
                                if (query.dynamic()) dynamicQueries++;
                                for (String table : query.tables()) {
                                    if (table.isBlank()) unresolvedTables++;
                                    else crudFacts++;
                                }
                                for (String procedure : query.storedProcedures()) {
                                    if (procedure.isBlank()) unresolvedProcedures++;
                                }
                                writer.write(toJson(query));
                                writer.newLine();
                                for (String table : query.tables()) {
                                    writer.write(toCrudJson(query, table));
                                    writer.newLine();
                                }
                            }
                        } else {
                            sqlFiles++;
                            for (Db2QueryArtifact query : parseSql(source, relative, fileSha)) {
                                queryFacts++;
                                crudFacts += query.tables().size();
                                writer.write(toJson(query));
                                writer.newLine();
                                for (String table : query.tables()) {
                                    writer.write(toCrudJson(query, table));
                                    writer.newLine();
                                }
                            }
                        }
                    } catch (Exception exception) {
                        parseFailures++;
                        writer.write("{\"kind\":\"DB2_LINEAGE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                        writer.newLine();
                    }
                }
                batch.clear();
                System.gc();
            }
        }
        return new Db2LineageSummary(javaFiles, sqlFiles, queryFacts, dynamicQueries,
                crudFacts, unresolvedTables, unresolvedProcedures, parseFailures);
    }

    public List<Db2QueryArtifact> parseJava(Path source, String relative,
                                           String fileSha) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(source);
        List<Db2QueryArtifact> queries = new ArrayList<>();
        Set<String> queryKeys = new LinkedHashSet<>();
        for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
            String declaringType = method.findAncestor(ClassOrInterfaceDeclaration.class)
                    .flatMap(type -> type.getFullyQualifiedName())
                    .orElse(method.findAncestor(ClassOrInterfaceDeclaration.class)
                            .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));
            java.util.Map<String, String> builderSql = reconstructDynamicBuilders(method);
            java.util.Map<String, String> variableSql = new LinkedHashMap<>();

            for (VariableDeclarator variable : method.findAll(VariableDeclarator.class)) {
                String sql = reconstruct(variable.getInitializer().orElse(null));
                if (looksLikeSql(sql)) {
                    variableSql.put(variable.getNameAsString(), sql);
                    addUnique(queries, queryKeys, build(relative, declaringType,
                            method.getNameAsString(),
                            variable.getBegin().map(position -> position.line).orElse(0),
                            "UNKNOWN", sql, false, fileSha));
                }
            }
            for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                String called = call.getNameAsString();
                boolean jdbcCall = List.of("execute", "executeQuery", "executeUpdate",
                        "prepareStatement", "prepareCall").contains(called);
                boolean wrapperCall = isSqlWrapper(called);
                if (!jdbcCall && !wrapperCall || call.getArguments().isEmpty()) continue;
                if (wrapperCall) {
                    String sql = findSqlArgument(call, builderSql, variableSql);
                    if (sql.isBlank()) continue;
                    addUnique(queries, queryKeys, build(relative, declaringType,
                            method.getNameAsString(),
                            call.getBegin().map(position -> position.line).orElse(0),
                            wrapperJdbcType(called), sql,
                            containsDynamicSql(call, sql), fileSha));
                    continue;
                }
                String sql = reconstruct(call.getArgument(0));
                boolean dynamic = call.getArgument(0).isNameExpr()
                        || call.getArgument(0).isBinaryExpr()
                        || call.getArgument(0).findFirst(MethodCallExpr.class).isPresent();
                if (call.getArgument(0).isNameExpr()) {
                    String name = call.getArgument(0).asNameExpr().getNameAsString();
                    if (builderSql.containsKey(name)) {
                        sql = builderSql.get(name);
                        dynamic = true;
                    }
                }
                if (call.getArgument(0).isMethodCallExpr()
                        && "toString".equals(call.getArgument(0).asMethodCallExpr().getNameAsString())
                        && call.getArgument(0).asMethodCallExpr().getScope().isPresent()) {
                    String builderName = call.getArgument(0).asMethodCallExpr()
                            .getScope().get().toString();
                    if (builderSql.containsKey(builderName)) {
                        sql = builderSql.get(builderName);
                        dynamic = true;
                    }
                }
                if (sql.isBlank()) {
                    sql = call.getArgument(0).toString();
                    dynamic = true;
                }
                String jdbcType = switch (called) {
                    case "prepareCall" -> "CallableStatement";
                    case "prepareStatement" -> "PreparedStatement";
                    default -> "Statement";
                };
                addUnique(queries, queryKeys, build(relative, declaringType, method.getNameAsString(),
                        call.getBegin().map(position -> position.line).orElse(0),
                        jdbcType, sql, dynamic, fileSha));
            }
        }
        return queries;
    }

    private static boolean isSqlWrapper(String methodName) {
        String upper = methodName.toUpperCase(Locale.ROOT);
        return upper.contains("SQLSELECT")
                || upper.contains("SQLINSERT")
                || upper.contains("SQLUPDATE")
                || upper.contains("SQLDELETE")
                || upper.contains("SQLEXECUTE")
                || upper.contains("SQLCALL");
    }

    private static String wrapperJdbcType(String methodName) {
        return methodName.toUpperCase(Locale.ROOT).contains("SQLCALL")
                ? "CallableStatement" : "SQL_WRAPPER";
    }

    private static String findSqlArgument(MethodCallExpr call,
                                          java.util.Map<String, String> builderSql,
                                          java.util.Map<String, String> variableSql) {
        for (var argument : call.getArguments()) {
            String sql = reconstruct(argument);
            if (argument.isNameExpr()) {
                String name = argument.asNameExpr().getNameAsString();
                sql = builderSql.getOrDefault(name, variableSql.getOrDefault(name, sql));
            } else if (argument.isMethodCallExpr()
                    && argument.asMethodCallExpr().getScope().isPresent()) {
                String name = argument.asMethodCallExpr().getScope().get().toString();
                sql = builderSql.getOrDefault(name, variableSql.getOrDefault(name, sql));
            }
            if (looksLikeSql(sql)) return sql;
        }
        return "";
    }

    private static boolean containsDynamicSql(MethodCallExpr call, String sql) {
        return call.getArguments().stream().anyMatch(argument ->
                argument.isNameExpr() || argument.isBinaryExpr()
                        || argument.isMethodCallExpr())
                || sql.contains("?")
                || sql.contains("$(")
                || sql.contains("#(");
    }

    private static void addUnique(List<Db2QueryArtifact> queries, Set<String> keys,
                                  Db2QueryArtifact query) {
        String key = query.sourceFile() + "|" + query.declaringMethod()
                + "|" + query.sqlText();
        if (keys.add(key)) {
            queries.add(query);
            return;
        }
        for (int index = 0; index < queries.size(); index++) {
            Db2QueryArtifact existing = queries.get(index);
            String existingKey = existing.sourceFile() + "|" + existing.declaringMethod()
                    + "|" + existing.sqlText();
            if (key.equals(existingKey)) {
                queries.set(index, query);
                return;
            }
        }
    }

    public List<Db2QueryArtifact> parseSql(Path source, String relative,
                                           String fileSha) throws IOException {
        String sql = Files.readString(source, StandardCharsets.UTF_8);
        List<Db2QueryArtifact> queries = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?is)(SELECT\\b.*?|INSERT\\b.*?|UPDATE\\b.*?|DELETE\\b.*?"
                        + "|MERGE\\b.*?|CALL\\b.*?|VALUES\\b.*?)(?:;|$)")
                .matcher(sql);
        while (matcher.find()) {
            queries.add(build(relative, "", "", lineNumber(sql, matcher.start()),
                    "STATIC_SQL", matcher.group(1).trim(), false, fileSha));
        }
        return queries;
    }

    private Db2QueryArtifact build(String sourceFile, String declaringType,
                                   String declaringMethod, int line,
                                   String jdbcType, String sql, boolean dynamic,
                                   String sha256) {
        return new Db2QueryArtifact(
                sourceFile,
                declaringType,
                declaringMethod,
                line,
                jdbcType,
                operation(sql),
                sql.replaceAll("\\s+", " ").trim(),
                dynamic,
                extractTables(sql),
                extractColumns(sql),
                extractProcedures(sql),
                extractDb2Features(sql),
                sha256);
    }

    private static java.util.Map<String, String> reconstructDynamicBuilders(
            MethodDeclaration method) {
        java.util.Map<String, String> builders = new java.util.LinkedHashMap<>();
        for (VariableDeclarator variable : method.findAll(VariableDeclarator.class)) {
            String typeName = variable.getTypeAsString();
            if (!typeName.contains("StringBuilder")
                    && !typeName.contains("StringBuffer")) continue;
            StringBuilder sql = new StringBuilder();
            var initializer = variable.getInitializer();
            if (initializer.isPresent() && initializer.get().isObjectCreationExpr()) {
                var arguments = initializer.get().asObjectCreationExpr().getArguments();
                if (!arguments.isEmpty()
                        && arguments.get(0).isStringLiteralExpr()) {
                    sql.append(arguments.get(0).asStringLiteralExpr().getValue());
                }
            }
            for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                if (!call.getScope().isPresent()
                        || !call.getScope().get().toString().equals(variable.getNameAsString())
                        || !"append".equals(call.getNameAsString())
                        || call.getArguments().isEmpty()) continue;
                var argument = call.getArgument(0);
                if (argument.isStringLiteralExpr()) {
                    sql.append(argument.asStringLiteralExpr().getValue());
                } else if (argument.isNameExpr()) {
                    sql.append('?').append(argument.asNameExpr().getNameAsString());
                } else {
                    sql.append('?');
                }
            }
            builders.put(variable.getNameAsString(), sql.toString());
        }
        return builders;
    }

    private static String reconstruct(com.github.javaparser.ast.expr.Expression expression) {
        if (expression == null) return "";
        if (expression.isStringLiteralExpr()) return expression.asStringLiteralExpr().getValue();
        if (expression.isBinaryExpr()) {
            BinaryExpr binary = expression.asBinaryExpr();
            if (binary.getOperator() == BinaryExpr.Operator.PLUS) {
                return reconstruct(binary.getLeft()) + reconstruct(binary.getRight());
            }
        }
        if (expression.isNameExpr()) return "?" + expression.toString();
        if (expression.isMethodCallExpr()) return "?" + expression.toString();
        return expression.toString();
    }

    private static boolean looksLikeSql(String sql) {
        String upper = sql.trim().toUpperCase(Locale.ROOT);
        return upper.startsWith("SELECT") || upper.startsWith("INSERT")
                || upper.startsWith("UPDATE") || upper.startsWith("DELETE")
                || upper.startsWith("MERGE") || upper.startsWith("CALL")
                || upper.startsWith("VALUES");
    }

    private static String operation(String sql) {
        String upper = sql.trim().toUpperCase(Locale.ROOT);
        if (upper.startsWith("SELECT")) return "SELECT";
        if (upper.startsWith("INSERT")) return "INSERT";
        if (upper.startsWith("UPDATE")) return "UPDATE";
        if (upper.startsWith("DELETE")) return "DELETE";
        if (upper.startsWith("MERGE")) return "MERGE";
        if (upper.startsWith("CALL")) return "CALL";
        if (upper.startsWith("VALUES")) return "VALUES";
        return "UNKNOWN";
    }

    private static List<String> extractTables(String sql) {
        Set<String> tables = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN|UPDATE|INTO|MERGE\\s+INTO|TABLE)\\s+"
                        + "(?:ONLY\\s+)?(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?")
                .matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            tables.add((schema.isBlank() ? "" : schema + ".") + name);
        }
        return List.copyOf(tables);
    }

    private static List<String> extractColumns(String sql) {
        List<String> columns = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:SELECT|SET)\\s+(.+?)(?:\\s+FROM\\b|\\s+WHERE\\b|$)")
                .matcher(sql);
        while (matcher.find()) {
            for (String column : matcher.group(1).split(",")) {
                String value = column.trim().replaceAll("(?i)^DISTINCT\\s+", "")
                        .replaceAll("\\s+AS\\s+.*$", "");
                if (!value.isBlank() && !"*".equals(value)) columns.add(value);
            }
        }
        return columns;
    }

    private static List<String> extractProcedures(String sql) {
        List<String> procedures = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)^\\s*CALL\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?")
                .matcher(sql);
        if (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            procedures.add((schema.isBlank() ? "" : schema + ".") + matcher.group(2));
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

    private static int lineNumber(String sql, int offset) {
        int line = 1;
        for (int index = 0; index < offset; index++) {
            if (sql.charAt(index) == '\n') line++;
        }
        return line;
    }

    private static String toCrudJson(Db2QueryArtifact query, String table) {
        String procedure = query.storedProcedures().isEmpty()
                ? "" : query.storedProcedures().getFirst();
        return "{\"kind\":\"CRUD_MATRIX\",\"javaType\":\"" + escape(query.declaringType())
                + "\",\"javaMethod\":\"" + escape(query.declaringMethod())
                + "\",\"jdbcType\":\"" + escape(query.jdbcType())
                + "\",\"operation\":\"" + escape(query.operation())
                + "\",\"tableName\":\"" + escape(table)
                + "\",\"columnNames\":" + toJsonArray(query.columns())
                + ",\"storedProcedure\":\"" + escape(procedure)
                + "\",\"sqlText\":\"" + escape(query.sqlText())
                + "\",\"dynamic\":" + query.dynamic()
                + ",\"db2Features\":" + toJsonArray(query.db2Features())
                + ",\"sourceFile\":\"" + escape(query.sourceFile())
                + "\",\"lineNumber\":" + query.line()
                + ",\"sha256\":\"" + escape(query.sha256()) + "\"}";
    }

    private static String toJson(Db2QueryArtifact query) {
        return "{\"kind\":\"DB2_QUERY\",\"sourceFile\":\"" + escape(query.sourceFile())
                + "\",\"declaringType\":\"" + escape(query.declaringType())
                + "\",\"declaringMethod\":\"" + escape(query.declaringMethod())
                + "\",\"line\":" + query.line()
                + ",\"jdbcType\":\"" + escape(query.jdbcType())
                + "\",\"operation\":\"" + escape(query.operation())
                + "\",\"sqlText\":\"" + escape(query.sqlText())
                + "\",\"dynamic\":" + query.dynamic()
                + ",\"tables\":" + toJsonArray(query.tables())
                + ",\"columns\":" + toJsonArray(query.columns())
                + ",\"storedProcedures\":" + toJsonArray(query.storedProcedures())
                + ",\"db2Features\":" + toJsonArray(query.db2Features())
                + ",\"sha256\":\"" + escape(query.sha256()) + "\"}";
    }

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(Db2LineageParser::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}

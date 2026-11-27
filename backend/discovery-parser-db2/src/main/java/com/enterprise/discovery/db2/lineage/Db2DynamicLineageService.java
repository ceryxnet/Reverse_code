package com.enterprise.discovery.db2.lineage;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.IfStmt;
import com.github.javaparser.ast.stmt.WhileStmt;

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

public final class Db2DynamicLineageService {
    private static final int BATCH_SIZE = 500;

    public LineageSummary parseBatch(List<Path> sources, Path root,
                                     Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        Totals totals = new Totals();
        Set<String> queryKeys = new LinkedHashSet<>();
        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                List<Path> batch = new ArrayList<>(sources.subList(start,
                        Math.min(start + BATCH_SIZE, sources.size())));
                for (Path source : batch) {
                    String relative = root.relativize(source).toString().replace('\\', '/');
                    String sha = Sha256.hash(source);
                    try {
                        CompilationUnit unit = StaticJavaParser.parse(source);
                        for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
                            String declaringType = method.findAncestor(
                                    ClassOrInterfaceDeclaration.class)
                                    .flatMap(type -> type.getFullyQualifiedName())
                                    .orElse(method.findAncestor(
                                            ClassOrInterfaceDeclaration.class)
                                            .map(ClassOrInterfaceDeclaration::getNameAsString)
                                            .orElse(""));
                            Map<String, String> builderSql = reconstructBuilders(method);
                            for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                                String called = call.getNameAsString();
                                boolean jdbcCall = List.of("execute", "executeQuery",
                                        "executeUpdate", "prepareStatement", "prepareCall",
                                        "query", "update", "executeBatch").contains(called);
                                boolean wrapperCall = isSqlWrapper(called);
                                if (!jdbcCall && !wrapperCall
                                        || call.getArguments().isEmpty()) continue;
                                if (wrapperCall) {
                                    String wrapperSql = findSqlArgument(call, builderSql);
                                    if (wrapperSql.isBlank()) continue;
                                    String normalized = Db2SqlNormalizer.normalize(wrapperSql);
                                    SqlFact wrapperFact = new SqlFact(
                                            relative, declaringType,
                                            method.getNameAsString(),
                                            call.getBegin().map(position -> position.line)
                                                    .orElse(0),
                                            wrapperJdbcType(called), operation(normalized),
                                            normalized, true, extractTables(normalized),
                                            extractColumns(normalized),
                                            extractProcedures(normalized),
                                            extractDb2Features(normalized), sha);
                                    writeFact(writer, totals, wrapperFact, queryKeys);
                                    continue;
                                }
                                String sql = extractSql(call, builderSql);
                                if (sql.isBlank()) continue;
                                String jdbcType = "prepareCall".equals(called)
                                        ? "CallableStatement"
                                        : "prepareStatement".equals(called)
                                        ? "PreparedStatement" : "Statement";
                                boolean dynamic = call.getArgument(0).isNameExpr()
                                        || call.getArgument(0).isMethodCallExpr()
                                        || call.getArgument(0).isBinaryExpr();
                                String normalized = Db2SqlNormalizer.normalize(sql);
                                SqlFact fact = new SqlFact(
                                        relative, declaringType, method.getNameAsString(),
                                        call.getBegin().map(position -> position.line).orElse(0),
                                        jdbcType, operation(normalized), normalized,
                                        dynamic, extractTables(normalized),
                                        extractColumns(normalized),
                                        extractProcedures(normalized),
                                        extractDb2Features(normalized), sha);
                                writeFact(writer, totals, fact, queryKeys);
                            }
                        }
                        totals.javaFiles++;
                    } catch (Exception exception) {
                        totals.parseFailures++;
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
        return new LineageSummary(totals.javaFiles, totals.queryFacts,
                totals.dynamicQueries, totals.crudFacts,
                totals.unresolvedTables, totals.unresolvedProcedures,
                totals.parseFailures);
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
                                          Map<String, String> builders) {
        for (Expression argument : call.getArguments()) {
            String sql = extractExpressionText(argument);
            if (argument.isNameExpr()) {
                sql = builders.getOrDefault(argument.asNameExpr().getNameAsString(),
                        extractExpressionText(argument));
            } else if (argument.isMethodCallExpr()
                    && argument.asMethodCallExpr().getScope().isPresent()) {
                String scope = argument.asMethodCallExpr().getScope().get().toString();
                sql = builders.getOrDefault(scope, extractExpressionText(argument));
            }
            String upper = sql.trim().toUpperCase(Locale.ROOT);
            if (upper.startsWith("SELECT") || upper.startsWith("INSERT")
                    || upper.startsWith("UPDATE") || upper.startsWith("DELETE")
                    || upper.startsWith("MERGE") || upper.startsWith("CALL")
                    || upper.startsWith("VALUES")) {
                return sql;
            }
        }
        return "";
    }

    private static void writeFact(BufferedWriter writer, Totals totals, SqlFact fact,
                                  Set<String> queryKeys)
            throws IOException {
        String key = fact.sourceFile() + "|" + fact.javaMethod() + "|" + fact.sqlText();
        if (!queryKeys.add(key)) return;
        totals.queryFacts++;
        if (fact.dynamic()) totals.dynamicQueries++;
        totals.crudFacts += fact.tables().size();
        writer.write(toJson(fact));
        writer.newLine();
        for (String table : fact.tables()) {
            writer.write(toCrudJson(fact, table));
            writer.newLine();
        }
    }

    private static Map<String, String> reconstructBuilders(MethodDeclaration method) {
        Map<String, String> builders = new LinkedHashMap<>();
        for (var variable : method.findAll(com.github.javaparser.ast.body.VariableDeclarator.class)) {
            String typeName = variable.getTypeAsString();
            if (!typeName.contains("StringBuilder")
                    && !typeName.contains("StringBuffer")) continue;
            StringBuilder sql = new StringBuilder();
            var initializer = variable.getInitializer();
            if (initializer.isPresent()
                    && initializer.get().isObjectCreationExpr()) {
                var arguments = initializer.get().asObjectCreationExpr().getArguments();
                if (!arguments.isEmpty()) {
                    sql.append(extractExpressionText(arguments.get(0)));
                }
            }
            for (MethodCallExpr call : method.findAll(MethodCallExpr.class)) {
                if (!call.getScope().isPresent()
                        || !call.getScope().get().toString().equals(variable.getNameAsString())
                        || !"append".equals(call.getNameAsString())
                        || call.getArguments().isEmpty()) continue;
                var argument = call.getArgument(0);
                if (isConditionalAppend(call)) {
                    sql.append(" [CONDITIONAL_CLAUSE] ");
                    continue;
                }
                if (argument.isStringLiteralExpr()) {
                    sql.append(argument.asStringLiteralExpr().getValue());
                } else if (argument.isBinaryExpr()) {
                    sql.append(extractExpressionText(argument));
                } else if (argument.isNameExpr()) {
                    sql.append(" ?");
                } else {
                    sql.append(" [CONDITIONAL_CLAUSE] ");
                }
            }
            builders.put(variable.getNameAsString(), sql.toString());
        }
        return builders;
    }

    private static boolean isConditionalAppend(MethodCallExpr call) {
        return call.findAncestor(IfStmt.class).isPresent()
                || call.findAncestor(ForStmt.class).isPresent()
                || call.findAncestor(ForEachStmt.class).isPresent()
                || call.findAncestor(WhileStmt.class).isPresent()
                || call.findAncestor(DoStmt.class).isPresent();
    }

    private static String extractExpressionText(Expression expression) {
        if (expression.isStringLiteralExpr()) {
            return expression.asStringLiteralExpr().getValue();
        }
        if (expression.isBinaryExpr()) {
            BinaryExpr binary = expression.asBinaryExpr();
            if (binary.getOperator() == BinaryExpr.Operator.PLUS) {
                String left = extractExpressionText(binary.getLeft());
                String right = extractExpressionText(binary.getRight());
                if (!left.contains("[CONDITIONAL_CLAUSE]")
                        || !right.contains("[CONDITIONAL_CLAUSE]")) {
                    return left + right;
                }
            }
            return "[CONDITIONAL_CLAUSE]";
        }
        if (expression.isNameExpr()) {
            return "?";
        }
        return "[CONDITIONAL_CLAUSE]";
    }

    private static String extractSql(MethodCallExpr call,
                                     Map<String, String> builders) {
        if (call.getArguments().isEmpty()) return "";
        var argument = call.getArgument(0);
        if (argument.isStringLiteralExpr()) {
            return argument.asStringLiteralExpr().getValue();
        }
        if (argument.isNameExpr()) {
            String name = argument.asNameExpr().getNameAsString();
            return builders.getOrDefault(name, "?" + name);
        }
        if (argument.isBinaryExpr()) {
            return argument.toString();
        }
        if (argument.isMethodCallExpr()
                && "toString".equals(argument.asMethodCallExpr().getNameAsString())
                && argument.asMethodCallExpr().getScope().isPresent()) {
            String builderName = argument.asMethodCallExpr()
                    .getScope().get().toString();
            return builders.getOrDefault(builderName, "?" + builderName);
        }
        return argument.toString();
    }

    private static String operation(String sql) {
        String upper = sql.trim().toUpperCase(Locale.ROOT);
        if (upper.matches("^\\s*(?:\\{\\s*)?CALL\\b.*")) return "EXEC";
        if (upper.startsWith("SELECT")) return "R";
        if (upper.startsWith("INSERT")) return "C";
        if (upper.startsWith("UPDATE")) return "U";
        if (upper.startsWith("DELETE")) return "D";
        if (upper.startsWith("MERGE")) return "C";
        if (upper.startsWith("CALL")) return "EXEC";
        return "UNKNOWN";
    }

    private static List<String> extractTables(String sql) {
        Set<String> tables = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN|UPDATE|INTO|MERGE\\s+INTO)\\s+"
                        + "(?:ONLY\\s+)?(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?")
                .matcher(sql);
        while (matcher.find()) {
            String schema = matcher.group(1) == null ? "" : matcher.group(1);
            String name = matcher.group(2);
            tables.add((schema.isBlank() ? "" : schema + ".") + name);
        }
        Map<String, String> aliasMap = new LinkedHashMap<>();
        Matcher aliasMatcher = Pattern.compile(
                "(?i)\\b(?:FROM|JOIN)\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?\\s+(?:AS\\s+)?([A-Za-z]\\w*)")
                .matcher(sql);
        while (aliasMatcher.find()) {
            String schema = aliasMatcher.group(1) == null ? "" : aliasMatcher.group(1);
            String table = aliasMatcher.group(2);
            String alias = aliasMatcher.group(3);
            String qualified = (schema.isBlank() ? "" : schema + ".") + table;
            aliasMap.put(alias.toUpperCase(Locale.ROOT), qualified);
            tables.add(qualified);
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
                String value = column.trim()
                        .replaceAll("(?i)^DISTINCT\\s+", "")
                        .replaceAll("\\s+AS\\s+.*$", "");
                if (!value.isBlank() && !"*".equals(value)
                        && !value.matches("(?i)^COUNT\\s*\\(")
                        && !columns.contains(value)) columns.add(value);
            }
        }
        return columns;
    }

    private static List<String> extractProcedures(String sql) {
        List<String> procedures = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "(?i)^\\s*(?:\\{\\s*)?CALL\\s+(?:\"?([\\w$#]+)\"?\\.)?\"?([\\w$#]+)\"?")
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
        if (upper.matches("(?s).*\\bWITH\\s+(UR|CS|RS|RR)\\b.*"))
            features.add("ISOLATION");
        if (upper.contains("FETCH FIRST")) features.add("FETCH_FIRST");
        if (upper.contains("OPTIMIZE FOR")) features.add("OPTIMIZE_FOR");
        if (upper.contains("SYSIBM.SYSDUMMY1")) features.add("SYSDUMMY1");
        if (upper.matches("(?s).*\\bNEXTVAL\\b.*")) features.add("SEQUENCE");
        if (upper.contains("MERGE INTO")) features.add("MERGE");
        if (upper.contains("VALUES")) features.add("VALUES");
        if (upper.contains("CALL")) features.add("CALL");
        return features;
    }

    private static String toJson(SqlFact fact) {
        return "{\"kind\":\"DB2_QUERY\",\"sourceFile\":\"" + escape(fact.sourceFile())
                + "\",\"javaType\":\"" + escape(fact.javaType())
                + "\",\"javaMethod\":\"" + escape(fact.javaMethod())
                + "\",\"line\":" + fact.line()
                + ",\"jdbcType\":\"" + escape(fact.jdbcType())
                + "\",\"operation\":\"" + escape(fact.operation())
                + "\",\"sqlText\":\"" + escape(fact.sqlText())
                + "\",\"dynamic\":" + fact.dynamic()
                + ",\"tables\":" + toJsonArray(fact.tables())
                + ",\"columns\":" + toJsonArray(fact.columns())
                + ",\"storedProcedures\":" + toJsonArray(fact.storedProcedures())
                + ",\"db2Features\":" + toJsonArray(fact.db2Features())
                + ",\"sha256\":\"" + escape(fact.sha256()) + "\"}";
    }

    private static String toCrudJson(SqlFact fact, String table) {
        String procedure = fact.storedProcedures().isEmpty()
                ? "" : fact.storedProcedures().getFirst();
        return "{\"kind\":\"CRUD_MATRIX\",\"javaType\":\"" + escape(fact.javaType())
                + "\",\"javaMethod\":\"" + escape(fact.javaMethod())
                + "\",\"jdbcType\":\"" + escape(fact.jdbcType())
                + "\",\"operation\":\"" + escape(fact.operation())
                + "\",\"tableName\":\"" + escape(table)
                + "\",\"columnNames\":" + toJsonArray(fact.columns())
                + ",\"storedProcedure\":\"" + escape(procedure)
                + "\",\"sqlText\":\"" + escape(fact.sqlText())
                + "\",\"dynamic\":" + fact.dynamic()
                + ",\"db2Features\":" + toJsonArray(fact.db2Features())
                + ",\"sourceFile\":\"" + escape(fact.sourceFile())
                + "\",\"lineNumber\":" + fact.line()
                + ",\"sha256\":\"" + escape(fact.sha256()) + "\"}";
    }

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(Db2DynamicLineageService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record SqlFact(String sourceFile, String javaType, String javaMethod,
                           int line, String jdbcType, String operation,
                           String sqlText, boolean dynamic, List<String> tables,
                           List<String> columns, List<String> storedProcedures,
                           List<String> db2Features, String sha256) {
    }

    private static final class Totals {
        long javaFiles;
        long queryFacts;
        long dynamicQueries;
        long crudFacts;
        long unresolvedTables;
        long unresolvedProcedures;
        long parseFailures;
    }
}

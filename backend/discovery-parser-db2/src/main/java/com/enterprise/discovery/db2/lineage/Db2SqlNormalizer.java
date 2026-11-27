package com.enterprise.discovery.db2.lineage;

import java.util.Locale;
import java.util.regex.Pattern;

public final class Db2SqlNormalizer {
    private Db2SqlNormalizer() {
    }

    public static String normalize(String sql) {
        if (sql == null) return "";
        String result = sql
                .replaceAll("(?is)/\\*.*?\\*/", " ")
                .replaceAll("\\s+", " ")
                .trim();
        result = normalizeDb2Isolation(result);
        result = normalizeFetch(result);
        result = normalizeOptimize(result);
        result = normalizeSysDummy(result);
        result = normalizeSequenceNextval(result);
        result = replaceNamedParameters(result);
        return result;
    }

    private static String normalizeDb2Isolation(String sql) {
        return sql.replaceAll("(?i)\\bWITH\\s+(UR|CS|RS|RR)\\b",
                "WITH $1");
    }

    private static String normalizeFetch(String sql) {
        return sql.replaceAll("(?i)\\bFETCH\\s+FIRST\\s+(\\d+|\\?)\\s+ROWS\\s+ONLY\\b",
                "FETCH FIRST $1 ROWS ONLY");
    }

    private static String normalizeOptimize(String sql) {
        return sql.replaceAll("(?i)\\bOPTIMIZE\\s+FOR\\s+(\\d+|\\?)\\s+ROWS\\b",
                "OPTIMIZE FOR $1 ROWS");
    }

    private static String normalizeSysDummy(String sql) {
        return sql.replaceAll("(?i)SYSIBM\\.SYSDUMMY1",
                "SYSIBM.SYSDUMMY1");
    }

    private static String normalizeSequenceNextval(String sql) {
        return sql.replaceAll("(?i)VALUES\\s+NEXTVAL\\s+FOR\\s+([\\w$#.]+)",
                "VALUES NEXTVAL FOR $1");
    }

    private static String replaceNamedParameters(String sql) {
        return sql.replaceAll("(?<!:):([A-Za-z][A-Za-z0-9_]*)", "?");
    }

    public static boolean isDb2DynamicTemplate(String sql) {
        String upper = sql.toUpperCase(Locale.ROOT);
        return upper.contains("[CONDITIONAL_CLAUSE]")
                || upper.contains("?")
                || upper.contains("WITH UR")
                || upper.contains("FETCH FIRST");
    }
}

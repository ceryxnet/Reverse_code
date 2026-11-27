package com.enterprise.discovery.parser.java.lineage;

import java.util.List;

public record Db2QueryArtifact(
        String sourceFile,
        String declaringType,
        String declaringMethod,
        int line,
        String jdbcType,
        String operation,
        String sqlText,
        boolean dynamic,
        List<String> tables,
        List<String> columns,
        List<String> storedProcedures,
        List<String> db2Features,
        String sha256) {
}

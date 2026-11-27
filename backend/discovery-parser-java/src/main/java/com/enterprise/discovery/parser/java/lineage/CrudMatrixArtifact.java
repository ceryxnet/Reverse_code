package com.enterprise.discovery.parser.java.lineage;

import java.util.List;

public record CrudMatrixArtifact(
        String javaType,
        String javaMethod,
        String jdbcType,
        String operation,
        String tableName,
        List<String> columns,
        String storedProcedure,
        String sqlText,
        boolean dynamic,
        List<String> db2Features,
        String sourceFile,
        int lineNumber,
        String sha256) {
}

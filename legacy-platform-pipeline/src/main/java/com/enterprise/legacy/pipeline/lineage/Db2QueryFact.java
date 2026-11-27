package com.enterprise.legacy.pipeline.lineage;

import java.util.List;

public record Db2QueryFact(
        String sourceFile,
        String declaringType,
        String declaringMethod,
        int line,
        String jdbcType,
        String operation,
        String sql,
        boolean dynamic,
        List<String> tables,
        List<String> columns,
        List<String> storedProcedures,
        List<String> db2Features) {
}

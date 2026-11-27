package com.enterprise.legacy.pipeline.lineage;

public record CrudLineageFact(
        String javaClass,
        String javaMethod,
        String jdbcType,
        String operation,
        String table,
        String sql) {
}

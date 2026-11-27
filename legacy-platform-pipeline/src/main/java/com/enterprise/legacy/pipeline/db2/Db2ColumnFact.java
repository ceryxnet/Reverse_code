package com.enterprise.legacy.pipeline.db2;

public record Db2ColumnFact(
        String name,
        String type,
        boolean nullable,
        boolean primaryKey,
        String defaultValue) {
}

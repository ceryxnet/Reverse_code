package com.enterprise.discovery.db2.model;

public record Db2ColumnArtifact(
        String name,
        String dataType,
        boolean nullable,
        boolean primaryKey,
        boolean foreignKey,
        String referencedTable,
        String referencedColumn,
        String defaultValue) {
}

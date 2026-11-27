package com.enterprise.discovery.parser.java.db2;

public record Db2ColumnArtifact(
        String name,
        String type,
        boolean nullable,
        boolean primaryKey,
        String defaultValue) {
}

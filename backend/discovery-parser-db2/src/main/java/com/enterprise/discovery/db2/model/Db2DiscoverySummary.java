package com.enterprise.discovery.db2.model;

public record Db2DiscoverySummary(
        String mode,
        long ddlFiles,
        long sqlFiles,
        long tables,
        long columns,
        long foreignKeys,
        long views,
        long aliases,
        long triggers,
        long procedures,
        long functions,
        long indexes,
        long packages,
        long parseFailures) {
}

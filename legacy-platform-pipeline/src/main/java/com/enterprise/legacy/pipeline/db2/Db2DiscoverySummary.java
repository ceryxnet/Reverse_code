package com.enterprise.legacy.pipeline.db2;

public record Db2DiscoverySummary(
        long ddlFiles,
        long sqlFiles,
        long tables,
        long views,
        long aliases,
        long triggers,
        long procedures,
        long functions,
        long indexes,
        long unchangedFiles,
        long parseFailures) {
}

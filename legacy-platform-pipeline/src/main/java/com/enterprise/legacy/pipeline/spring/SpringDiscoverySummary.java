package com.enterprise.legacy.pipeline.spring;

public record SpringDiscoverySummary(
        long xmlFiles,
        long javaFiles,
        long beans,
        long unresolvedWires,
        long transactionBoundaries,
        long aopFacts,
        long unchangedFiles,
        long parseFailures) {
}

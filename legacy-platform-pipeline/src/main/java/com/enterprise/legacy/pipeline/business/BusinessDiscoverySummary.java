package com.enterprise.legacy.pipeline.business;

public record BusinessDiscoverySummary(
        long semanticFacts,
        long flowFacts,
        long functionalAreas,
        long capabilities,
        long useCases,
        long processes,
        long rules,
        long evidenceLinks,
        long unchangedRuns,
        long parseFailures) {
}

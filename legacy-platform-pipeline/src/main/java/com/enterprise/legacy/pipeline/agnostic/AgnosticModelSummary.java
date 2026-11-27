package com.enterprise.legacy.pipeline.agnostic;

public record AgnosticModelSummary(
        long businessFacts,
        long services,
        long processes,
        long rules,
        long actors,
        long entities,
        long events,
        long commands,
        long policies,
        long bidirectionalLinks,
        long leakageMatches,
        long unchangedRuns,
        long parseFailures) {
}

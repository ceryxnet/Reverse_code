package com.enterprise.legacy.pipeline.modernization;

public record ModernizationSummary(
        long inputFacts,
        long boundedContexts,
        long aggregates,
        long domainEvents,
        long contextRelationships,
        long candidateServices,
        long openApiDrafts,
        long asyncApiDrafts,
        long evidenceLinks,
        long unresolvedBoundaries,
        long unchangedRuns,
        long parseFailures) {
}

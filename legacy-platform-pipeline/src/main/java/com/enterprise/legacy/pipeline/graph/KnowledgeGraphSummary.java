package com.enterprise.legacy.pipeline.graph;

public record KnowledgeGraphSummary(
        long inputFacts,
        long nodes,
        long relationships,
        long constraints,
        long indexes,
        long unchangedRuns,
        long parseFailures) {
}

package com.enterprise.legacy.pipeline.flow;

public record EndToEndFlowSummary(
        long webFacts,
        long ejbFacts,
        long springFacts,
        long lineageFacts,
        long flows,
        long resolvedVerticalFlows,
        long unresolvedSteps,
        long unchangedRuns,
        long parseFailures) {
}

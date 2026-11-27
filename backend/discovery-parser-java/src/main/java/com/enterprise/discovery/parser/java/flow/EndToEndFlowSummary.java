package com.enterprise.discovery.parser.java.flow;

public record EndToEndFlowSummary(
        long webFacts,
        long ejbFacts,
        long springFacts,
        long lineageFacts,
        long flows,
        long resolvedFlows,
        long unresolvedSteps,
        long parseFailures) {
}

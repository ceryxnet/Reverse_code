package com.enterprise.legacy.pipeline.callgraph;

public record CallGraphSummary(
        long javaFiles,
        long classFiles,
        long jarFiles,
        long methods,
        long resolvedEdges,
        long unresolvedEdges,
        long cyclicComponents,
        long deadCodeCandidates,
        long unchangedFiles,
        long parseFailures) {
}

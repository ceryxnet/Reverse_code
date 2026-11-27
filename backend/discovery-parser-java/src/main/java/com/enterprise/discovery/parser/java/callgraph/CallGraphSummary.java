package com.enterprise.discovery.parser.java.callgraph;

public record CallGraphSummary(
        long javaFiles,
        long classFiles,
        long archiveFiles,
        long methods,
        long resolvedEdges,
        long unresolvedEdges,
        long cyclicComponents,
        long deadCodeCandidates,
        long parseFailures) {
}

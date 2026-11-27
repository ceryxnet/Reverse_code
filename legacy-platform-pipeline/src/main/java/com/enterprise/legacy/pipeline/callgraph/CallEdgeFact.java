package com.enterprise.legacy.pipeline.callgraph;

public record CallEdgeFact(
        String caller,
        String callee,
        int line,
        String sourceFile,
        String resolution,
        String archiveName) {
}

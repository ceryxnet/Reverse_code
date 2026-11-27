package com.enterprise.discovery.parser.java.callgraph;

public record CallEdgeArtifact(
        String callerType,
        String callerMethod,
        String calleeType,
        String calleeMethod,
        int line,
        String sourceFile,
        String resolution,
        String archiveName,
        String sha256) {
}

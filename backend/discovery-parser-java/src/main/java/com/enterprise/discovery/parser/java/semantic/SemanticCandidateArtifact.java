package com.enterprise.discovery.parser.java.semantic;

import java.util.List;

public record SemanticCandidateArtifact(
        String sourceFile,
        String declaringType,
        String methodName,
        String signature,
        int line,
        long cyclomaticComplexity,
        List<String> annotations,
        String excerpt,
        String triageReason) {
}

package com.enterprise.discovery.parser.java.semantic;

public record SemanticFindingArtifact(
        String promptKey,
        String modelName,
        String sourceFile,
        String declaringType,
        String methodName,
        int line,
        String triageReason,
        String status,
        String responseJson,
        String timestamp) {
}

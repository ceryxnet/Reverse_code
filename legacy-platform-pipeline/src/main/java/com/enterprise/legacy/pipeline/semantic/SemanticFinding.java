package com.enterprise.legacy.pipeline.semantic;

public record SemanticFinding(
        String promptKey,
        String model,
        String sourceFile,
        String declaringType,
        String methodName,
        int line,
        String status,
        String response,
        String timestamp) {
}

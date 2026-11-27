package com.enterprise.legacy.pipeline.semantic;

import java.util.List;

public record SemanticCandidate(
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

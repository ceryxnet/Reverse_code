package com.enterprise.legacy.pipeline.parsing;

public record JavaParsingSummary(
        long parsedFiles,
        long failedFiles,
        long unchangedFiles,
        long typeFacts,
        long methodFacts,
        long reflectionFacts) {
}

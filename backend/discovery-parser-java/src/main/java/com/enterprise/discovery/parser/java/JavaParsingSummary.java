package com.enterprise.discovery.parser.java;

public record JavaParsingSummary(
        long parsedFiles,
        long failedFiles,
        long methodCount,
        long semanticMethodCount,
        long reflectionCallCount) {
}

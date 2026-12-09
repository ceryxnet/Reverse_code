package com.enterprise.discovery.parser.java.semantic;

import java.util.List;

public record SemanticJavaSourceSummary(
        String sourceFile,
        List<String> classes) {
}

package com.enterprise.discovery.parser.java.model;

import java.util.List;

public record JavaMethodArtifact(
        String declaringType,
        String name,
        String signature,
        String returnType,
        List<String> modifiers,
        List<String> annotations,
        List<String> parameters,
        List<String> exceptions,
        int beginLine,
        int endLine,
        long cyclomaticComplexity,
        boolean requiresSemanticAnalysis,
        String triageReason) {
}

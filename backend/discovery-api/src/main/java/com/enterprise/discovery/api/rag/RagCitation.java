package com.enterprise.discovery.api.rag;

public record RagCitation(
        String sourceFile,
        String javaType,
        String javaMethod,
        Integer line,
        String db2Object,
        String businessRuleId,
        String artifact) {
}

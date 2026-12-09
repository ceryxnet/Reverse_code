package com.enterprise.discovery.parser.java.semantic;

import java.util.List;
import java.util.Map;

public record SemanticDomainSummary(
        String domain,
        String module,
        long candidates,
        Map<String, Long> triageReasons,
        List<String> packages,
        List<SemanticJavaSourceSummary> javaSources) {
}

package com.enterprise.discovery.parser.java.semantic;

public record SemanticExtractionSummary(
        long candidates,
        long excludedBoilerplate,
        long cacheHits,
        long inferenceCalls,
        long failures,
        long circuitBreakerOpen,
        long payloadBytes) {
}

package com.enterprise.legacy.pipeline.semantic;

public record SemanticExtractionSummary(
        long candidates,
        long excludedBoilerplate,
        long cacheHits,
        long inferenceCalls,
        long failures,
        long circuitBreakerOpen,
        long payloadBytes) {
}

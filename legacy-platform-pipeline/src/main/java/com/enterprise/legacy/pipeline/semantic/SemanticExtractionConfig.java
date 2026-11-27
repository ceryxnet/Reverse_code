package com.enterprise.legacy.pipeline.semantic;

import java.time.Duration;

public record SemanticExtractionConfig(
        String aiNodeUrl,
        String model,
        Duration timeout,
        int maxAttempts,
        int maxPayloadCharacters,
        int circuitFailureThreshold,
        Duration circuitOpenDuration) {
    public SemanticExtractionConfig {
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
        if (maxPayloadCharacters < 256) throw new IllegalArgumentException("maxPayloadCharacters too small");
    }

    public static SemanticExtractionConfig defaults(String aiNodeUrl) {
        return new SemanticExtractionConfig(aiNodeUrl, "qwen2.5-coder-7b",
                Duration.ofSeconds(300), 5, 12000, 3,
                Duration.ofMinutes(1));
    }
}

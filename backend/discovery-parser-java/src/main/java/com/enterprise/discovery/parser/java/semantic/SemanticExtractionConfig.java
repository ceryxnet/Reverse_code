package com.enterprise.discovery.parser.java.semantic;

import java.time.Duration;

public record SemanticExtractionConfig(
        String aiNodeUrl,
        String modelName,
        Duration timeout,
        int maxAttempts,
        int maxPayloadCharacters,
        int circuitFailureThreshold,
        Duration circuitOpenDuration) {
    public SemanticExtractionConfig {
        if (aiNodeUrl == null || aiNodeUrl.isBlank()) {
            throw new IllegalArgumentException("aiNodeUrl must not be blank");
        }
        if (!aiNodeUrl.matches("(?i)^https?://.+")) {
            throw new IllegalArgumentException(
                    "aiNodeUrl must be an absolute http:// or https:// URL");
        }
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName must not be blank");
        }
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
        if (maxPayloadCharacters < 256) throw new IllegalArgumentException("Payload too small");
    }

    public static SemanticExtractionConfig defaults(String aiNodeUrl) {
        return new SemanticExtractionConfig(aiNodeUrl,
                "qwen2.5-coder:7b-instruct", Duration.ofSeconds(300), 5,
                12000, 3, Duration.ofMinutes(1));
    }
}

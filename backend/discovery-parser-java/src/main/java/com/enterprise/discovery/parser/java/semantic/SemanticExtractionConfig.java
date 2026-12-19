package com.enterprise.discovery.parser.java.semantic;

import java.time.Duration;

public record SemanticExtractionConfig(
        String aiNodeUrl,
        AiNodeProvider provider,
        String modelName,
        Duration timeout,
        int maxAttempts,
        int maxPayloadCharacters,
        int circuitFailureThreshold,
        Duration circuitOpenDuration,
        String apiKey) {
    public SemanticExtractionConfig {
        if (aiNodeUrl == null || aiNodeUrl.isBlank()) {
            throw new IllegalArgumentException("aiNodeUrl must not be blank");
        }
        if (!aiNodeUrl.matches("(?i)^https?://.+")) {
            throw new IllegalArgumentException(
                    "aiNodeUrl must be an absolute http:// or https:// URL");
        }
        if (provider == null) {
            throw new IllegalArgumentException("provider must not be null");
        }
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName must not be blank");
        }
        apiKey = apiKey == null ? "" : apiKey.trim();
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
        if (maxPayloadCharacters < 256) throw new IllegalArgumentException("Payload too small");
    }

    public SemanticExtractionConfig(
            String aiNodeUrl,
            AiNodeProvider provider,
            String modelName,
            Duration timeout,
            int maxAttempts,
            int maxPayloadCharacters,
            int circuitFailureThreshold,
            Duration circuitOpenDuration) {
        this(aiNodeUrl, provider, modelName, timeout, maxAttempts, maxPayloadCharacters,
                circuitFailureThreshold, circuitOpenDuration, "");
    }

    public SemanticExtractionConfig(
            String aiNodeUrl,
            String modelName,
            Duration timeout,
            int maxAttempts,
            int maxPayloadCharacters,
            int circuitFailureThreshold,
            Duration circuitOpenDuration) {
        this(aiNodeUrl, AiNodeProvider.OLLAMA, modelName, timeout, maxAttempts,
                maxPayloadCharacters, circuitFailureThreshold, circuitOpenDuration, "");
    }

    public static SemanticExtractionConfig defaults(String aiNodeUrl) {
        return defaults(aiNodeUrl, "qwen2.5-coder:7b-instruct");
    }

    public static SemanticExtractionConfig defaults(
            String aiNodeUrl, String modelName) {
        return defaults(aiNodeUrl, "ollama", modelName);
    }

    public static SemanticExtractionConfig defaults(
            String aiNodeUrl, String provider, String modelName) {
        return defaults(aiNodeUrl, provider, modelName, "");
    }

    public static SemanticExtractionConfig defaults(
            String aiNodeUrl, String provider, String modelName, String apiKey) {
        return new SemanticExtractionConfig(aiNodeUrl, AiNodeProvider.from(provider),
                modelName, Duration.ofSeconds(300), 5,
                12000, 3, Duration.ofMinutes(1), apiKey);
    }
}

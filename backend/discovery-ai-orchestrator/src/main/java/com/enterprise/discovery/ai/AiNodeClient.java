package com.enterprise.discovery.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

public final class AiNodeClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String modelName;
    private final Duration timeout;
    private final HttpClient httpClient;
    private final JdbcTemplate jdbcTemplate;
    private final Retry retry;
    private final CircuitBreaker circuitBreaker;

    public AiNodeClient(String baseUrl, String modelName, Duration timeout,
                        JdbcTemplate jdbcTemplate, int retryAttempts,
                        int failureThreshold) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.modelName = modelName;
        this.timeout = timeout;
        this.jdbcTemplate = jdbcTemplate;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .build();
        RetryConfig retryConfig = RetryConfig.custom()
                .maxAttempts(retryAttempts)
                .intervalFunction(io.github.resilience4j.core.IntervalFunction
                        .ofExponentialBackoff(Duration.ofMillis(500), 2.0))
                .retryOnException(exception ->
                        exception instanceof IOException
                                || exception instanceof InterruptedException)
                .build();
        this.retry = Retry.of("ai-node", retryConfig);
        CircuitBreakerConfig circuitConfig = CircuitBreakerConfig.custom()
                .failureRateThreshold(failureThreshold)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(2)
                .slidingWindowSize(Math.max(5, retryAttempts))
                .build();
        this.circuitBreaker = CircuitBreaker.of("ai-node", circuitConfig);
    }

    public String complete(String systemPrompt, String userPrompt) throws Exception {
        String promptKey = AiPromptKey.sha256(modelName, systemPrompt, userPrompt);
        String cached = findCache(promptKey);
        if (cached != null) return cached;

        java.util.concurrent.Callable<String> call = CircuitBreaker.decorateCallable(
                circuitBreaker, () -> retry.executeCallable(
                        () -> sendChat(systemPrompt, userPrompt)));
        String response = call.call();
        storeCache(promptKey, response);
        return response;
    }

    private String sendChat(String systemPrompt, String userPrompt) throws IOException,
            InterruptedException {
        Map<String, Object> body = Map.of(
                "model", modelName,
                "messages", java.util.List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)),
                "temperature", 0,
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", Map.of(
                                "name", "semantic_extraction",
                                "strict", true,
                                "schema", Map.of(
                                        "type", "object",
                                        "properties", Map.of(
                                                "businessRules", Map.of("type", "array",
                                                        "items", Map.of("type", "string")),
                                                "validations", Map.of("type", "array",
                                                        "items", Map.of("type", "string")),
                                                "formula", Map.of("type", "string"),
                                                "outcome", Map.of("type", "string")),
                                        "required", java.util.List.of(
                                                "businessRules", "validations", "formula", "outcome"),
                                        "additionalProperties", false))));
        String payload;
        try {
            payload = MAPPER.writeValueAsString(body);
        } catch (IOException exception) {
            throw exception;
        }
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/v1/chat/completions"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response =
                httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("AI node returned HTTP " + response.statusCode());
        }
        try {
            JsonNode root = MAPPER.readTree(response.body());
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (!content.isMissingNode() && !content.asText().isBlank()) {
                return content.asText();
            }
            JsonNode ollama = root.path("response");
            if (!ollama.isMissingNode()) return ollama.asText();
            return response.body();
        } catch (IOException exception) {
            throw new IOException("Invalid AI node response", exception);
        }
    }

    private String findCache(String promptKey) {
        if (jdbcTemplate == null) return null;
        try {
            return jdbcTemplate.query(
                    "SELECT response_json FROM llm_response_cache "
                            + "WHERE prompt_key = ? AND model_name = ?",
                    resultSet -> resultSet.next()
                            ? resultSet.getString("response_json") : null,
                    promptKey, modelName);
        } catch (Exception exception) {
            return null;
        }
    }

    private void storeCache(String promptKey, String response) {
        if (jdbcTemplate == null) return;
        int updated = jdbcTemplate.update(
                "UPDATE llm_response_cache "
                        + "SET response_json = ?, status = 'SUCCEEDED', "
                        + "updated_at = CURRENT_TIMESTAMP "
                        + "WHERE prompt_key = ? AND model_name = ?",
                response, promptKey, modelName);
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO llm_response_cache "
                            + "(prompt_key, model_name, response_json, status) "
                            + "VALUES (?, ?, ?, 'SUCCEEDED')",
                    promptKey, modelName, response);
        }
    }
}

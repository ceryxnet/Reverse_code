package com.enterprise.discovery.parser.java.semantic;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

public enum AiNodeProvider {
    OLLAMA("ollama"),
    LMSTUDIO("lmstudio"),
    LLAMACPP("llamacpp"),
    OPENAI("openai");

    private final String value;

    AiNodeProvider(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static AiNodeProvider from(String value) {
        if (value == null || value.isBlank()) return OLLAMA;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (AiNodeProvider provider : values()) {
            if (provider.value.equals(normalized)) return provider;
        }
        throw new IllegalArgumentException(
                "Unsupported AI provider '" + value
                        + "'. Expected ollama, lmstudio, llamacpp or openai.");
    }

    public static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null) return "";
        return baseUrl.trim().replaceAll("/+$", "");
    }

    public String modelsEndpoint(String baseUrl) {
        return normalizeBaseUrl(baseUrl)
                + (this == OLLAMA ? "/api/tags" : "/v1/models");
    }

    public List<String> extractModelNames(JsonNode response) {
        JsonNode models = response.path(this == OLLAMA ? "models" : "data");
        String idField = this == OLLAMA ? "name" : "id";
        TreeSet<String> names = new TreeSet<>();
        if (models.isArray()) {
            for (JsonNode model : models) {
                String name = model.path(idField).asText("");
                if (!name.isBlank()) names.add(name);
            }
        }
        return new ArrayList<>(names);
    }
}

package com.enterprise.discovery.api.rag;

public record RagQuery(String query, int limit, int offset) {
}

package com.enterprise.discovery.api.rag;

public record RagQuery(String query, String repository, int limit, int offset) {
}

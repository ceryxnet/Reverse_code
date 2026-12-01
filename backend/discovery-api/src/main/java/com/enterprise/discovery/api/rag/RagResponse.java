package com.enterprise.discovery.api.rag;

import java.util.List;

public record RagResponse(
        String answer,
        List<RagCitation> citations,
        List<String> matchedFacts,
        double score,
        int total,
        int offset,
        int limit) {
}

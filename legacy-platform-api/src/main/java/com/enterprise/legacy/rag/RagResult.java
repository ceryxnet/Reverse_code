package com.enterprise.legacy.rag;

import java.util.List;

public record RagResult(
        String answer,
        List<RagCitation> citations,
        List<String> matchedFacts,
        double score) {
}

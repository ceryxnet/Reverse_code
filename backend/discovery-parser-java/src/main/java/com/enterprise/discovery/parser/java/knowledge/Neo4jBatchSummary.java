package com.enterprise.discovery.parser.java.knowledge;

public record Neo4jBatchSummary(
        long inputFacts,
        long nodes,
        long relationships,
        long constraints,
        long indexes,
        long parseFailures) {
}

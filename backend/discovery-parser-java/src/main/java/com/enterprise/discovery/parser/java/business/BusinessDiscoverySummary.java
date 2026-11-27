package com.enterprise.discovery.parser.java.business;

public record BusinessDiscoverySummary(
        long semanticFacts,
        long flowFacts,
        long functionalAreas,
        long capabilities,
        long useCases,
        long processes,
        long rules,
        long evidenceLinks,
        long parseFailures) {
}

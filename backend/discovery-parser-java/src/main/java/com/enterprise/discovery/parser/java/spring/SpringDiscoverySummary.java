package com.enterprise.discovery.parser.java.spring;

public record SpringDiscoverySummary(
        long xmlFiles,
        long javaFiles,
        long beans,
        long unresolvedWires,
        long transactions,
        long aopFacts,
        long parseFailures) {
}

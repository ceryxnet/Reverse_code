package com.enterprise.discovery.parser.java.agnostic;

public record AgnosticModelSummary(
        long businessFacts,
        long services,
        long processes,
        long rules,
        long actors,
        long entities,
        long events,
        long commands,
        long policies,
        long leakageMatches,
        long bidirectionalLinks) {
}

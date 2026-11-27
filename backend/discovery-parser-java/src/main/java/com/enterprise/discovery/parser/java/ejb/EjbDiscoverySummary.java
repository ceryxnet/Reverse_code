package com.enterprise.discovery.parser.java.ejb;

public record EjbDiscoverySummary(
        long descriptors,
        long bindings,
        long javaFiles,
        long ejbBeans,
        long lookups,
        long resolvedLookups,
        long unresolvedLookups,
        long parseFailures) {
}

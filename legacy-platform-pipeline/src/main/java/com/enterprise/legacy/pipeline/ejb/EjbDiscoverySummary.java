package com.enterprise.legacy.pipeline.ejb;

public record EjbDiscoverySummary(
        long descriptorFiles,
        long bindingFiles,
        long javaFiles,
        long beans,
        long bindings,
        long lookups,
        long resolvedLookups,
        long unresolvedLookups,
        long unchangedFiles,
        long parseFailures) {
}

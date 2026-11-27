package com.enterprise.discovery.framework.ejb;

public record EjbDiscoverySummary(
        long descriptorFiles,
        long bindingFiles,
        long javaFiles,
        long ejbBeans,
        long ejbRefs,
        long jndiLookups,
        long resolvedCrossEarLookups,
        long unresolvedLookups,
        long parseFailures) {
}

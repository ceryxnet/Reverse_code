package com.enterprise.discovery.db2.lineage;

public record LineageSummary(
        long javaFiles,
        long queryFacts,
        long dynamicQueries,
        long crudFacts,
        long unresolvedTables,
        long unresolvedProcedures,
        long parseFailures) {
}

package com.enterprise.discovery.parser.java.lineage;

public record Db2LineageSummary(
        long javaFiles,
        long sqlFiles,
        long queryFacts,
        long dynamicQueries,
        long crudFacts,
        long unresolvedTables,
        long unresolvedProcedures,
        long parseFailures) {
}

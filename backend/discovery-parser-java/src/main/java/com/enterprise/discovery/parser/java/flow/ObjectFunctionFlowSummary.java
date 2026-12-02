package com.enterprise.discovery.parser.java.flow;

public record ObjectFunctionFlowSummary(
        long javaFiles,
        long entryPoints,
        long reachableMethods,
        long objectFunctionCalls,
        long resolvedCalls,
        long unresolvedCalls,
        long parseFailures) {
}

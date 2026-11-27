package com.enterprise.discovery.framework.spring;

public record SpringDiscoverySummary(
        long xmlFiles,
        long javaFiles,
        long beans,
        long wiringEdges,
        long unresolvedWires,
        long transactions,
        long aopRules,
        long ejbProxyBeans,
        long parseFailures) {
}

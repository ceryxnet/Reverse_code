package com.enterprise.discovery.framework.struts;

public record StrutsDiscoverySummary(
        long xmlFiles,
        long jspFiles,
        long formBeans,
        long actions,
        long forwards,
        long globalForwards,
        long navigationEdges,
        long validationRules,
        long unresolvedForwards,
        long parseFailures) {
}

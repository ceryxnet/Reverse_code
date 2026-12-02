package com.enterprise.discovery.parser.java.web;

public record WebDiscoverySummary(
        long xmlFiles,
        long jspFiles,
        long actions,
        long servlets,
        long forwards,
        long validationRules,
        long unresolvedForwards,
        long parseFailures) {
}

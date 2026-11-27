package com.enterprise.legacy.pipeline.web;

public record WebDiscoverySummary(
        long xmlFiles,
        long jspFiles,
        long actions,
        long formBeans,
        long tiles,
        long validations,
        long unresolvedForwards,
        long unchangedFiles,
        long parseFailures) {
}

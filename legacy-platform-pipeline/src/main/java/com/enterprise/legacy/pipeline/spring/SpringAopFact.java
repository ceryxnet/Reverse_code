package com.enterprise.legacy.pipeline.spring;

public record SpringAopFact(
        String sourceFile,
        String kind,
        String id,
        String expression,
        String advice,
        String method) {
}

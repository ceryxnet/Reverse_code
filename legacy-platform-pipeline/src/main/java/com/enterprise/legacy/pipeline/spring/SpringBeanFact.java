package com.enterprise.legacy.pipeline.spring;

import java.util.List;

public record SpringBeanFact(
        String sourceFile,
        String id,
        String name,
        String className,
        String scope,
        String lazyInit,
        List<String> refIds,
        List<String> autowireCandidates) {
}

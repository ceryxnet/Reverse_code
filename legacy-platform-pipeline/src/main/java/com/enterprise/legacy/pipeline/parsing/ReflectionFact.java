package com.enterprise.legacy.pipeline.parsing;

public record ReflectionFact(
        String declaringType,
        String method,
        String expression,
        int line,
        String kind) {
}

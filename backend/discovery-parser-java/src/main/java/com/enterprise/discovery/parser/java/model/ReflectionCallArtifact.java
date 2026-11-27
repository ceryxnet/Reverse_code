package com.enterprise.discovery.parser.java.model;

public record ReflectionCallArtifact(
        String declaringType,
        String methodName,
        int line,
        String expression,
        String literalArgument,
        String kind) {
}

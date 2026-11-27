package com.enterprise.legacy.pipeline.ejb;

public record JndiLookupFact(
        String sourceFile,
        String declaringType,
        int line,
        String jndiName,
        String lookupExpression) {
}

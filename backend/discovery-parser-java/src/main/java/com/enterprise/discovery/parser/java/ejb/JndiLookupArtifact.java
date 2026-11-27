package com.enterprise.discovery.parser.java.ejb;

public record JndiLookupArtifact(
        String sourceFile,
        String declaringType,
        int line,
        String jndiName,
        String lookupExpression,
        boolean resolved,
        String earName) {
}

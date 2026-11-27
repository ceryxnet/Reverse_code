package com.enterprise.legacy.pipeline.ejb;

public record JndiBindingFact(
        String sourceFile,
        String ejbName,
        String interfaceName,
        String jndiName,
        String earName,
        boolean resolved) {
}

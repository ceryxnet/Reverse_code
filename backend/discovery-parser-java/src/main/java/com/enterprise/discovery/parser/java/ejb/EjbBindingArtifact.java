package com.enterprise.discovery.parser.java.ejb;

import java.util.List;

public record EjbBindingArtifact(
        String sourceFile,
        String ejbName,
        String ejbKind,
        String implementationType,
        String homeInterface,
        String remoteInterface,
        String localInterface,
        String jndiName,
        String earName,
        List<String> unresolvedBindings,
        String sha256) {
}

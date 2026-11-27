package com.enterprise.discovery.parser.java.spring;

import java.util.List;

public record SpringTransactionArtifact(
        String sourceFile,
        String declaringType,
        String methodName,
        String propagation,
        String isolation,
        String rollbackFor,
        List<String> aopPointcuts,
        String sha256) {
}

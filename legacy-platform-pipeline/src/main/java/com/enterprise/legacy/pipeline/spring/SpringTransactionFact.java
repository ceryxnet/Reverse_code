package com.enterprise.legacy.pipeline.spring;

import java.util.List;

public record SpringTransactionFact(
        String sourceFile,
        String kind,
        String target,
        String propagation,
        String isolation,
        String rollbackFor,
        List<String> methods) {
}

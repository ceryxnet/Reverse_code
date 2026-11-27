package com.enterprise.legacy.pipeline.parsing;

import java.util.List;

public record JavaMethodFact(
        String declaringType,
        String name,
        String returnType,
        String signature,
        int line,
        List<String> annotations,
        List<String> parameterTypes,
        long cyclomaticComplexity) {
}

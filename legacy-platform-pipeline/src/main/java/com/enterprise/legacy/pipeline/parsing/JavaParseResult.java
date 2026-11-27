package com.enterprise.legacy.pipeline.parsing;

import java.util.List;

public record JavaParseResult(
        String relativePath,
        String sha256,
        String packageName,
        List<String> imports,
        List<JavaTypeFact> types,
        List<JavaMethodFact> methods,
        List<ReflectionFact> reflections,
        List<String> parseProblems,
        boolean parsed) {
}

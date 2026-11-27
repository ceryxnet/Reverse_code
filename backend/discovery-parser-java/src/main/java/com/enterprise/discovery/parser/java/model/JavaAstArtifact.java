package com.enterprise.discovery.parser.java.model;

import java.util.List;

public record JavaAstArtifact(
        String sourceFile,
        String sha256,
        String packageName,
        List<String> imports,
        List<JavaTypeArtifact> types,
        List<JavaMethodArtifact> methods,
        List<JavaFieldArtifact> fields,
        List<ReflectionCallArtifact> reflectionCalls,
        boolean parsed,
        String parseError) {
}

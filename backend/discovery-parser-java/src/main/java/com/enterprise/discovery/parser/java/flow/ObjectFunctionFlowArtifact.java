package com.enterprise.discovery.parser.java.flow;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ObjectFunctionFlowArtifact(
        String flowId,
        String repository,
        String entryType,
        String entryName,
        String entryClass,
        String objectFunction,
        String objectName,
        String functionCode,
        String resolutionKind,
        String resolutionKey,
        String configSource,
        String declaringType,
        String declaringMethod,
        String sourceFile,
        int line,
        List<String> callPath,
        List<String> sourceRefs,
        String sha256) {
    @JsonProperty("kind")
    public String kind() {
        return "OBJECT_FUNCTION_FLOW";
    }
}

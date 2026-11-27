package com.enterprise.discovery.parser.java.web;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record StrutsActionArtifact(
        String sourceFile,
        String actionPath,
        String actionName,
        String actionType,
        String formName,
        String inputPage,
        List<StrutsForwardArtifact> forwards,
        String sha256) {
    @JsonProperty("kind")
    public String kind() {
        return "STRUTS_ACTION";
    }
}

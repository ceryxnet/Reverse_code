package com.enterprise.discovery.parser.java.web;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ServletArtifact(
        String sourceFile,
        String servletName,
        String servletClass,
        List<String> urlPatterns,
        List<String> lifecycleMethods,
        String loadOnStartup,
        String declarationType,
        String sha256) {
    @JsonProperty("kind")
    public String kind() {
        return "SERVLET";
    }
}

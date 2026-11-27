package com.enterprise.discovery.parser.java.model;

import java.util.List;

public record JavaFieldArtifact(
        String declaringType,
        String name,
        String type,
        List<String> modifiers,
        List<String> annotations,
        int beginLine) {
}

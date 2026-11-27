package com.enterprise.discovery.parser.java.model;

import java.util.List;

public record JavaTypeArtifact(
        String name,
        String kind,
        List<String> modifiers,
        List<String> annotations,
        String superclass,
        List<String> interfaces,
        int beginLine,
        int endLine,
        boolean innerClass) {
}

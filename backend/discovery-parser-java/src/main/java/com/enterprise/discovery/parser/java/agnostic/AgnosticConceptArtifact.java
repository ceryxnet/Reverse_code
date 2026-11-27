package com.enterprise.discovery.parser.java.agnostic;

import java.util.List;

public record AgnosticConceptArtifact(
        String conceptId,
        String kind,
        String name,
        String area,
        String description,
        List<String> actors,
        List<String> evidenceRefs,
        List<String> legacyLinks,
        String sha256) {
}

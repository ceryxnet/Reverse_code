package com.enterprise.discovery.parser.java.business;

import java.util.List;

public record BusinessConceptArtifact(
        String conceptId,
        String kind,
        String name,
        String functionalArea,
        String description,
        List<String> actors,
        List<String> rules,
        List<String> evidenceRefs,
        String sha256) {
}

package com.enterprise.discovery.parser.java.modernization;

import java.util.List;

public record DddArtifact(
        String kind,
        String id,
        String name,
        String boundedContext,
        String description,
        List<String> aggregates,
        List<String> commands,
        List<String> events,
        List<String> evidenceRefs,
        List<String> legacyLinks,
        String sha256) {
}

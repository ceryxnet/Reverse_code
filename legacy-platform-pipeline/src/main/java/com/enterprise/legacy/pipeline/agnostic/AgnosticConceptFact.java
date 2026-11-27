package com.enterprise.legacy.pipeline.agnostic;

import java.util.List;

public record AgnosticConceptFact(
        String id,
        String kind,
        String name,
        String area,
        String description,
        List<String> actors,
        List<String> evidenceRefs,
        List<String> legacyLinks) {
}

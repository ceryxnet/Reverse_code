package com.enterprise.legacy.pipeline.modernization;

import java.util.List;

public record DddFact(
        String kind,
        String id,
        String name,
        String boundedContext,
        String description,
        List<String> aggregates,
        List<String> commands,
        List<String> events,
        List<String> evidenceRefs,
        List<String> legacyLinks) {
}

package com.enterprise.legacy.pipeline.business;

import java.util.List;

public record BusinessConceptFact(
        String id,
        String kind,
        String name,
        String area,
        String description,
        List<String> actors,
        List<String> rules,
        List<String> evidence) {
}

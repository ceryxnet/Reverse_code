package com.enterprise.legacy.pipeline.graph;

import java.util.Map;

public record GraphRelationshipFact(
        String startNodeId,
        String endNodeId,
        String type,
        Map<String, String> properties) {
}

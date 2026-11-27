package com.enterprise.discovery.parser.java.knowledge;

import java.util.Map;

public record GraphRelationshipArtifact(
        String startId,
        String endId,
        String type,
        Map<String, String> properties) {
}

package com.enterprise.discovery.parser.java.knowledge;

import java.util.Map;

public record GraphNodeArtifact(
        String id,
        String label,
        Map<String, String> properties) {
}

package com.enterprise.legacy.pipeline.graph;

import java.util.Map;

public record GraphNodeFact(String id, String label, Map<String, String> properties) {
}

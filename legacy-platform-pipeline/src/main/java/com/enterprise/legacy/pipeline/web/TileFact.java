package com.enterprise.legacy.pipeline.web;

import java.util.Map;

public record TileFact(
        String sourceFile,
        String name,
        String path,
        String extendsName,
        Map<String, String> attributes) {
}

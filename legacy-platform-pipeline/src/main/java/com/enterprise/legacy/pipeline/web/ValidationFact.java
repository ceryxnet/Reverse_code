package com.enterprise.legacy.pipeline.web;

import java.util.List;

public record ValidationFact(
        String sourceFile,
        String formName,
        String field,
        String property,
        List<String> validators,
        List<String> dependencies) {
}

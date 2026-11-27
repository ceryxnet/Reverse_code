package com.enterprise.legacy.pipeline.web;

import java.util.List;

public record StrutsActionFact(
        String sourceFile,
        String path,
        String name,
        String type,
        String parameter,
        String scope,
        String input,
        String validate,
        List<StrutsForwardFact> forwards) {
}

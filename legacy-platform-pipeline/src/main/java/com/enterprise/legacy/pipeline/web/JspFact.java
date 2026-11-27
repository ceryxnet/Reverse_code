package com.enterprise.legacy.pipeline.web;

import java.util.List;

public record JspFact(
        String sourceFile,
        String title,
        List<String> customTags,
        List<String> forms,
        List<String> actions,
        List<String> forwards,
        List<String> scriptlets) {
}

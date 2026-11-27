package com.enterprise.legacy.pipeline.docs;

public record DocumentationSummary(
        long inputFacts,
        long markdownFiles,
        long asciiDocFiles,
        long htmlFiles,
        long mermaidFiles,
        long plantUmlFiles,
        long drawIoFiles,
        long openApiFiles,
        long brokenLinks,
        long missingCitations,
        long unchangedRuns,
        long parseFailures) {
}

package com.enterprise.legacy.pipeline.semantic;

import java.nio.file.Path;

public final class SemanticExtractionCli {
    private SemanticExtractionCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            throw new IllegalArgumentException(
                    "Usage: SemanticExtractionCli <source-root> <output-directory> <ai-node-url>");
        }
        SemanticExtractionSummary result = new SemanticExtractionService(
                SemanticExtractionConfig.defaults(args[2]))
                .extract(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "candidates=" + result.candidates()
                        + " excluded=" + result.excludedBoilerplate()
                        + " cacheHits=" + result.cacheHits()
                        + " inferenceCalls=" + result.inferenceCalls()
                        + " failures=" + result.failures()
                        + " circuitOpen=" + result.circuitBreakerOpen()
                        + " payloadBytes=" + result.payloadBytes());
    }
}

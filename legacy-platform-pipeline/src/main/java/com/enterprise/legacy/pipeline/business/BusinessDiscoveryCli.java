package com.enterprise.legacy.pipeline.business;

import java.nio.file.Path;

public final class BusinessDiscoveryCli {
    private BusinessDiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: BusinessDiscoveryCli <pipeline-jsonl-directory> <output-directory>");
        }
        BusinessDiscoverySummary result =
                new BusinessDiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "semantic=" + result.semanticFacts()
                        + " flows=" + result.flowFacts()
                        + " areas=" + result.functionalAreas()
                        + " capabilities=" + result.capabilities()
                        + " useCases=" + result.useCases()
                        + " processes=" + result.processes()
                        + " rules=" + result.rules()
                        + " evidence=" + result.evidenceLinks()
                        + " unchanged=" + result.unchangedRuns()
                        + " failures=" + result.parseFailures());
    }
}

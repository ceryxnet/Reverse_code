package com.enterprise.legacy.pipeline.modernization;

import java.nio.file.Path;

public final class ModernizationDiscoveryCli {
    private ModernizationDiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: ModernizationDiscoveryCli <agnostic-model-directory> <output-directory>");
        }
        ModernizationSummary result =
                new ModernizationDiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "facts=" + result.inputFacts()
                        + " contexts=" + result.boundedContexts()
                        + " aggregates=" + result.aggregates()
                        + " events=" + result.domainEvents()
                        + " relationships=" + result.contextRelationships()
                        + " services=" + result.candidateServices()
                        + " openapi=" + result.openApiDrafts()
                        + " asyncapi=" + result.asyncApiDrafts()
                        + " evidence=" + result.evidenceLinks()
                        + " unresolved=" + result.unresolvedBoundaries()
                        + " unchanged=" + result.unchangedRuns()
                        + " failures=" + result.parseFailures());
    }
}

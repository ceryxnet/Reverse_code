package com.enterprise.legacy.pipeline.agnostic;

import java.nio.file.Path;

public final class AgnosticModelCli {
    private AgnosticModelCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: AgnosticModelCli <business-catalog-directory> <output-directory>");
        }
        AgnosticModelSummary result =
                new AgnosticModelService().build(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "facts=" + result.businessFacts()
                        + " services=" + result.services()
                        + " processes=" + result.processes()
                        + " rules=" + result.rules()
                        + " actors=" + result.actors()
                        + " entities=" + result.entities()
                        + " events=" + result.events()
                        + " commands=" + result.commands()
                        + " policies=" + result.policies()
                        + " links=" + result.bidirectionalLinks()
                        + " leakage=" + result.leakageMatches()
                        + " unchanged=" + result.unchangedRuns()
                        + " failures=" + result.parseFailures());
    }
}

package com.enterprise.legacy.pipeline.flow;

import java.nio.file.Path;

public final class EndToEndFlowCli {
    private EndToEndFlowCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: EndToEndFlowCli <pipeline-jsonl-directory> <output-directory>");
        }
        EndToEndFlowSummary result =
                new EndToEndFlowService().correlate(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "web=" + result.webFacts()
                        + " ejb=" + result.ejbFacts()
                        + " spring=" + result.springFacts()
                        + " lineage=" + result.lineageFacts()
                        + " flows=" + result.flows()
                        + " resolved=" + result.resolvedVerticalFlows()
                        + " unresolvedSteps=" + result.unresolvedSteps()
                        + " unchanged=" + result.unchangedRuns()
                        + " failures=" + result.parseFailures());
    }
}

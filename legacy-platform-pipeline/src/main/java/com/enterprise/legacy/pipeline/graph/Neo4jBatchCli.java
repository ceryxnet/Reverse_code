package com.enterprise.legacy.pipeline.graph;

import java.nio.file.Path;

public final class Neo4jBatchCli {
    private Neo4jBatchCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: Neo4jBatchCli <pipeline-jsonl-directory> <output-directory>");
        }
        KnowledgeGraphSummary result =
                new Neo4jBatchService().build(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "facts=" + result.inputFacts()
                        + " nodes=" + result.nodes()
                        + " relationships=" + result.relationships()
                        + " constraints=" + result.constraints()
                        + " indexes=" + result.indexes()
                        + " unchanged=" + result.unchangedRuns()
                        + " failures=" + result.parseFailures());
    }
}

package com.enterprise.legacy.pipeline.callgraph;

import java.nio.file.Path;

public final class CallGraphCli {
    private CallGraphCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: CallGraphCli <source-root> <output-directory>");
        }
        CallGraphSummary result =
                new CallGraphService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "java=" + result.javaFiles()
                        + " class=" + result.classFiles()
                        + " jar=" + result.jarFiles()
                        + " methods=" + result.methods()
                        + " resolved=" + result.resolvedEdges()
                        + " unresolved=" + result.unresolvedEdges()
                        + " cycles=" + result.cyclicComponents()
                        + " deadCandidates=" + result.deadCodeCandidates()
                        + " unchanged=" + result.unchangedFiles()
                        + " failures=" + result.parseFailures());
    }
}

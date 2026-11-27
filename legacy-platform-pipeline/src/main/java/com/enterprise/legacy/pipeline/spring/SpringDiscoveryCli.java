package com.enterprise.legacy.pipeline.spring;

import java.nio.file.Path;

public final class SpringDiscoveryCli {
    private SpringDiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: SpringDiscoveryCli <source-root> <output-directory>");
        }
        SpringDiscoverySummary result =
                new SpringDiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "xml=" + result.xmlFiles()
                        + " java=" + result.javaFiles()
                        + " beans=" + result.beans()
                        + " unresolvedWires=" + result.unresolvedWires()
                        + " transactions=" + result.transactionBoundaries()
                        + " aop=" + result.aopFacts()
                        + " unchanged=" + result.unchangedFiles()
                        + " failures=" + result.parseFailures());
    }
}

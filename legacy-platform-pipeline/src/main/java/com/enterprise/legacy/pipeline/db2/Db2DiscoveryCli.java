package com.enterprise.legacy.pipeline.db2;

import java.nio.file.Path;

public final class Db2DiscoveryCli {
    private Db2DiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: Db2DiscoveryCli <db2look-root> <output-directory>");
        }
        Db2DiscoverySummary result =
                new Db2DiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "ddl=" + result.ddlFiles()
                        + " sql=" + result.sqlFiles()
                        + " tables=" + result.tables()
                        + " views=" + result.views()
                        + " aliases=" + result.aliases()
                        + " triggers=" + result.triggers()
                        + " procedures=" + result.procedures()
                        + " functions=" + result.functions()
                        + " indexes=" + result.indexes()
                        + " unchanged=" + result.unchangedFiles()
                        + " failures=" + result.parseFailures());
    }
}

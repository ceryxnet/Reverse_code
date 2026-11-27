package com.enterprise.legacy.pipeline.lineage;

import java.nio.file.Path;

public final class Db2LineageCli {
    private Db2LineageCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: Db2LineageCli <java-or-sql-root> <output-directory>");
        }
        Db2LineageSummary result =
                new Db2LineageService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "java=" + result.javaFiles()
                        + " sql=" + result.sqlFiles()
                        + " queries=" + result.queryFacts()
                        + " dynamic=" + result.dynamicQueries()
                        + " crud=" + result.crudFacts()
                        + " unresolvedTables=" + result.unresolvedTables()
                        + " unresolvedProcedures=" + result.unresolvedProcedures()
                        + " unchanged=" + result.unchangedFiles()
                        + " failures=" + result.parseFailures());
    }
}

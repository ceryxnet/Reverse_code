package com.enterprise.legacy.pipeline.discovery;

import java.nio.file.Path;

public final class SourceDiscoveryCli {
    private SourceDiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: SourceDiscoveryCli <source-root> <output-directory>");
        }
        SourceDiscoveryResult result =
                new SourceDiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "scanned=" + result.scannedFiles()
                        + " changed=" + result.changedFiles()
                        + " unchanged=" + result.unchangedFiles()
                        + " javaLoc=" + result.javaLoc()
                        + " jspLoc=" + result.jspLoc()
                        + " xmlLoc=" + result.xmlLoc()
                        + " sqlLoc=" + result.sqlLoc()
                        + " ddlLoc=" + result.ddlLoc()
                        + " ear=" + result.earCount()
                        + " war=" + result.warCount()
                        + " jar=" + result.jarCount());
    }
}

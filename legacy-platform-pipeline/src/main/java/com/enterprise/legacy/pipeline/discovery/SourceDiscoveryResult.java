package com.enterprise.legacy.pipeline.discovery;

public record SourceDiscoveryResult(
        long scannedFiles,
        long changedFiles,
        long unchangedFiles,
        long javaLoc,
        long jspLoc,
        long xmlLoc,
        long sqlLoc,
        long ddlLoc,
        long earCount,
        long warCount,
        long jarCount) {
}

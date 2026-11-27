package com.enterprise.legacy.pipeline.discovery;

import java.nio.file.Path;

public record SourceRecord(
        String relativePath,
        SourceKind kind,
        String sha256,
        long sizeBytes,
        long loc,
        long cyclomaticComplexity,
        String archiveName,
        String change) {

    public static SourceRecord newRecord(Path root, Path path, SourceKind kind,
                                         String sha256, long sizeBytes, long loc,
                                         long complexity, String archiveName, String change) {
        return new SourceRecord(
                root.toAbsolutePath().normalize().relativize(path.toAbsolutePath().normalize()).toString()
                        .replace('\\', '/'),
                kind,
                sha256,
                sizeBytes,
                loc,
                complexity,
                archiveName,
                change);
    }
}

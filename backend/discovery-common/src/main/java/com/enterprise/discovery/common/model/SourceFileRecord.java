package com.enterprise.discovery.common.model;

public record SourceFileRecord(
        long id,
        String relativePath,
        SourceType sourceType,
        ModuleType moduleType,
        String earName,
        String sha256,
        long sizeBytes,
        long totalLines,
        long codeLines,
        long commentLines,
        FileStatus status,
        String discoveredAt) {

    public static SourceFileRecord withoutDatabaseId(String relativePath, SourceType sourceType,
                                                      ModuleType moduleType, String earName,
                                                      String sha256, long sizeBytes,
                                                      long totalLines, long codeLines,
                                                      long commentLines, FileStatus status) {
        return new SourceFileRecord(0, relativePath, sourceType, moduleType, earName,
                sha256, sizeBytes, totalLines, codeLines, commentLines, status, null);
    }
}

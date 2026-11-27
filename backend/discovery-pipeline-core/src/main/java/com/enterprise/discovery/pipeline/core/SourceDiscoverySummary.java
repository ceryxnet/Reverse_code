package com.enterprise.discovery.pipeline.core;

public record SourceDiscoverySummary(
        long totalFiles,
        long newFiles,
        long modifiedFiles,
        long unchangedFiles,
        long deletedFiles,
        long totalLines,
        long codeLines,
        long commentLines) {
}

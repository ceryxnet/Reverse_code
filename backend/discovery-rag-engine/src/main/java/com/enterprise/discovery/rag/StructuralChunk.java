package com.enterprise.discovery.rag;

public record StructuralChunk(
        String chunkId,
        String sourceFile,
        String kind,
        String name,
        int startLine,
        int endLine,
        String content,
        String sha256) {
}

package com.enterprise.discovery.parser.java.db2;

import java.util.List;

public record Db2ObjectArtifact(
        String sourceFile,
        String kind,
        String schemaName,
        String objectName,
        String definition,
        List<Db2ColumnArtifact> columns,
        List<String> references,
        String sha256) {
}

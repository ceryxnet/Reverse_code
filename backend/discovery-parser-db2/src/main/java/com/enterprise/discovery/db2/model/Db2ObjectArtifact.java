package com.enterprise.discovery.db2.model;

import java.util.List;

public record Db2ObjectArtifact(
        String kind,
        String schemaName,
        String objectName,
        String sourceFile,
        String definition,
        List<Db2ColumnArtifact> columns,
        List<String> references,
        List<Db2ParameterArtifact> parameters,
        String sha256) {
}

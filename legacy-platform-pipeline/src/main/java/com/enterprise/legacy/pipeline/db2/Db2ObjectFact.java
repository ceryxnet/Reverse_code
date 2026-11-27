package com.enterprise.legacy.pipeline.db2;

import java.util.List;

public record Db2ObjectFact(
        String sourceFile,
        String kind,
        String schemaName,
        String objectName,
        String definition,
        List<Db2ColumnFact> columns,
        List<String> dependencies) {
}

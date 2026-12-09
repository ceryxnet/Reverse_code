package com.enterprise.discovery.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class Fase4GraphEngineTest {
    @Test
    void exposesConstraintsAndImpactAnalytics() {
        assertTrue(Neo4jConstraintCatalog.constraints().size() >= 19);
        assertTrue(Neo4jConstraintCatalog.allowedLabel("DB2Table"));
        assertTrue(Neo4jConstraintCatalog.allowedRelationship("PART_OF_FLOW"));
        assertTrue(Neo4jConstraintCatalog.allowedRelationship("RESOLVES_FUNCTION"));
        assertTrue(Neo4jConstraintCatalog.constraints().stream()
                .allMatch(constraint -> constraint.contains(
                        "(n.repository, n.key)")));

        var catalog = CypherAnalyticsCatalog.queries();
        assertTrue(catalog.get("impact-table-to-jsp").contains("DB2Table"));
        assertTrue(catalog.get("cross-ear-coupling").contains("ModuleEAR"));
        assertTrue(catalog.get("hotspot-methods").contains("fanOut"));
        assertEquals(3, catalog.size());
    }
}

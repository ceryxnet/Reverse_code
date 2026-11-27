package com.enterprise.discovery.db2.lineage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class Db2SqlNormalizerTest {
    @Test
    void normalizesDb2IsolationFetchOptimizeSysDummyAndNamedParameters() {
        String sql = """
                SELECT NEXTVAL FOR APP.SEQ FROM SYSIBM.SYSDUMMY1
                WHERE ID=:customerId WITH UR
                FETCH FIRST 100 ROWS ONLY
                OPTIMIZE FOR 10 ROWS
                """;
        String normalized = Db2SqlNormalizer.normalize(sql);
        assertTrue(normalized.contains("WITH UR"));
        assertTrue(normalized.contains("FETCH FIRST 100 ROWS ONLY"));
        assertTrue(normalized.contains("OPTIMIZE FOR 10 ROWS"));
        assertTrue(normalized.contains("SYSIBM.SYSDUMMY1"));
        assertTrue(normalized.contains("NEXTVAL FOR"));
        assertTrue(normalized.contains("?"));
    }
}

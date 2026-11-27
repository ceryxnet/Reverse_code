package com.enterprise.discovery.db2.lineage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class Db2DynamicLineageServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void reconstructsConditionalStringBufferWithDb2ClausesAndAliases() throws Exception {
        Path root = tempDir.resolve("java");
        Files.createDirectories(root);
        Files.writeString(root.resolve("FidoDao.java"),
                """
                package com.example;
                public class FidoDao {
                    public void find(java.sql.Connection connection, String stato) throws Exception {
                        StringBuffer sql = new StringBuffer(
                            "SELECT c.ID, o.TOTALE FROM APP.CLIENTI c "
                            + "JOIN APP.ORDINI o ON c.ID=o.ID_CLIENTE "
                            + "WHERE c.ID=?");
                        if (stato != null) {
                            sql.append(" AND c.STATO=?");
                        }
                        sql.append(" WITH UR FETCH FIRST 100 ROWS ONLY");
                        connection.prepareStatement(sql.toString()).executeQuery();
                    }
                }
                """, StandardCharsets.UTF_8);

        LineageSummary summary =
                new Db2DynamicLineageService().parseBatch(List.of(root.resolve("FidoDao.java")),
                        root, tempDir.resolve("sql_lineage.jsonl"));

        assertEquals(1, summary.javaFiles());
        assertTrue(summary.queryFacts() >= 1);
        assertTrue(summary.dynamicQueries() >= 1);
        assertTrue(summary.crudFacts() >= 2);
        String jsonl = Files.readString(tempDir.resolve("sql_lineage.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("APP.CLIENTI"));
        assertTrue(jsonl.contains("APP.ORDINI"));
        assertTrue(jsonl.contains("[CONDITIONAL_CLAUSE]"));
        assertTrue(jsonl.contains("WITH UR"));
        assertTrue(jsonl.contains("FETCH FIRST"));
        assertTrue(jsonl.contains("\"kind\":\"CRUD_MATRIX\""));
    }

    @Test
    void extractsCallableStatementAndStoredProcedureMapping() throws Exception {
        Path root = tempDir.resolve("java");
        Files.createDirectories(root);
        Files.writeString(root.resolve("FidoDao.java"),
                """
                package com.example;
                public class FidoDao {
                    public void execute(java.sql.Connection connection) throws Exception {
                        java.sql.CallableStatement statement =
                            connection.prepareCall("{call APP.CALCOLA_FIDO(?, ?)}");
                        statement.execute();
                    }
                }
                """, StandardCharsets.UTF_8);

        LineageSummary summary =
                new Db2DynamicLineageService().parseBatch(List.of(root.resolve("FidoDao.java")),
                        root, tempDir.resolve("sql_lineage.jsonl"));

        assertTrue(summary.queryFacts() >= 1);
        String jsonl = Files.readString(tempDir.resolve("sql_lineage.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"jdbcType\":\"CallableStatement\""));
        assertTrue(jsonl.contains("APP.CALCOLA_FIDO"));
        assertTrue(jsonl.contains("\"operation\":\"EXEC\""));
    }

    @Test
    void extractsRbsOrcSqlWrapperCalls() throws Exception {
        Path root = tempDir.resolve("wrapper");
        Files.createDirectories(root);
        Files.writeString(root.resolve("LegacyDao.java"),
                """
                package com.example;
                public class LegacyDao {
                    public void read(Object caller) throws Exception {
                        StringBuffer sql = new StringBuffer("SELECT ID FROM APP.CLIENTI ");
                        sql.append("WHERE STATO=?");
                        RbsOrc.SQLSelect(caller, sql.toString(), "A");
                    }
                }
                """, StandardCharsets.UTF_8);

        LineageSummary summary =
                new Db2DynamicLineageService().parseBatch(
                        List.of(root.resolve("LegacyDao.java")),
                        root, tempDir.resolve("wrapper.jsonl"));

        assertEquals(1, summary.queryFacts());
        assertTrue(Files.readString(tempDir.resolve("wrapper.jsonl"))
                .contains("\"jdbcType\":\"SQL_WRAPPER\""));
    }
}

package com.enterprise.discovery.parser.java.lineage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class Db2LineageParserTest {
    @TempDir
    Path tempDir;

    @Test
    void extractsStaticDynamicPreparedCallableDb2FeaturesAndCrud() throws Exception {
        Path root = tempDir.resolve("java");
        Files.createDirectories(root);
        Files.writeString(root.resolve("OrderDao.java"),
                """
                package com.example;
                public class OrderDao {
                    public void read(java.sql.Connection connection) throws Exception {
                        connection.prepareStatement("SELECT ID, STATUS FROM APP.ORDERS FETCH FIRST 10 ROWS ONLY WITH UR");
                        connection.prepareCall("CALL APP.SYNC_ORDER(?)");
                    }
                    public void dynamic(java.sql.Connection connection, String status) throws Exception {
                        String sql = "UPDATE APP.ORDERS SET STATUS=?";
                        sql += " WHERE STATUS='" + status + "'";
                        connection.createStatement().executeUpdate(sql);
                    }
                    public void merge(java.sql.Connection connection) throws Exception {
                        connection.createStatement().execute("MERGE INTO APP.ORDERS o USING APP.STAGING s ON o.ID=s.ID");
                    }
                }
                """, StandardCharsets.UTF_8);

        Db2LineageSummary summary =
                new Db2LineageParser().parseBatch(List.of(root.resolve("OrderDao.java")),
                        root, tempDir.resolve("lineage-output.jsonl"));

        assertEquals(1, summary.javaFiles());
        assertTrue(summary.queryFacts() >= 4);
        assertTrue(summary.dynamicQueries() >= 1);
        assertTrue(summary.crudFacts() >= 3);
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("lineage-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"operation\":\"SELECT\""));
        assertTrue(jsonl.contains("\"operation\":\"CALL\""));
        assertTrue(jsonl.contains("\"operation\":\"MERGE\""));
        assertTrue(jsonl.contains("\"dynamic\":true"));
        assertTrue(jsonl.contains("WITH UR"));
        assertTrue(jsonl.contains("FETCH FIRST N ROWS ONLY"));
    }

    @Test
    void reconstructsStringBuilderStringBufferAndCrudMatrix() throws Exception {
        Path root = tempDir.resolve("java-builder");
        Files.createDirectories(root);
        Files.writeString(root.resolve("BuilderDao.java"),
                """
                package com.example;
                public class BuilderDao {
                    public void read(java.sql.Connection connection) throws Exception {
                        StringBuilder sql = new StringBuilder("SELECT ID FROM ");
                        sql.append("APP.ORDERS ");
                        sql.append("WITH UR");
                        connection.prepareStatement(sql.toString()).executeQuery();
                    }
                    public void call(java.sql.Connection connection) throws Exception {
                        StringBuffer sql = new StringBuffer("CALL ");
                        sql.append("APP.SYNC_ORDER(?)");
                        connection.prepareCall(sql.toString()).execute();
                    }
                }
                """, StandardCharsets.UTF_8);

        Db2LineageSummary summary =
                new Db2LineageParser().parseBatch(List.of(root.resolve("BuilderDao.java")),
                        root, tempDir.resolve("builder-lineage.jsonl"));

        assertEquals(1, summary.javaFiles());
        assertTrue(summary.queryFacts() >= 2);
        assertTrue(summary.dynamicQueries() >= 2);
        assertTrue(summary.crudFacts() >= 1);
        String jsonl = Files.readString(tempDir.resolve("builder-lineage.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"CRUD_MATRIX\""));
        assertTrue(jsonl.contains("APP.ORDERS"));
        assertTrue(jsonl.contains("APP.SYNC_ORDER"));
    }

    @Test
    void extractsApplicationSqlWrappers() throws Exception {
        Path root = tempDir.resolve("wrapper-java");
        Files.createDirectories(root);
        Files.writeString(root.resolve("LegacyService.java"),
                """
                package com.example;
                public class LegacyService {
                    public void find(Object caller) throws Exception {
                        StringBuffer sql = new StringBuffer("SELECT C.ID FROM APP.CLIENTI C");
                        sql.append(" WHERE C.COD=?");
                        RbsOrc.SQLSelect(caller, sql.toString(), "01");
                    }
                    public void update(Object caller) throws Exception {
                        String statement = "UPDATE APP.CLIENTI SET NOME=? WHERE ID=?";
                        RbsOrc.SQLUpdate(caller, statement, "NOME", 1);
                    }
                }
                """, StandardCharsets.UTF_8);

        Db2LineageSummary summary =
                new Db2LineageParser().parseBatch(List.of(root.resolve("LegacyService.java")),
                        root, tempDir.resolve("wrapper-lineage.jsonl"));

        assertEquals(2, summary.queryFacts());
        String jsonl = Files.readString(tempDir.resolve("wrapper-lineage.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("APP.CLIENTI"));
        assertTrue(jsonl.contains("\"jdbcType\":\"SQL_WRAPPER\""));
    }
}

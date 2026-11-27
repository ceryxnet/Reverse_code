package com.enterprise.legacy.pipeline.lineage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Db2LineageServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void extractsStaticPreparedCallableDynamicAndDb2Features() throws Exception {
        Path source = tempDir.resolve("java");
        Files.createDirectories(source);
        Files.writeString(source.resolve("OrderDao.java"),
                """
                package com.example;
                public class OrderDao {
                    public void read(java.sql.Connection connection) throws Exception {
                        java.sql.Statement statement = connection.createStatement();
                        statement.executeQuery("SELECT ID, STATUS FROM APP.ORDERS WHERE ID=1 FETCH FIRST 10 ROWS ONLY WITH UR");
                        java.sql.PreparedStatement prepared =
                            connection.prepareStatement("UPDATE APP.ORDERS SET STATUS=? WHERE ID=?");
                        prepared.executeUpdate();
                        java.sql.CallableStatement call =
                            connection.prepareCall("CALL APP.SYNC_ORDER(?)");
                        call.execute();
                    }
                    public void dynamic(java.sql.Connection connection, String status) throws Exception {
                        StringBuilder sql = new StringBuilder("SELECT * FROM APP.ORDERS");
                        sql.append(" WHERE STATUS='").append(status).append("' WITH UR");
                        connection.createStatement().executeQuery(sql.toString());
                    }
                    public void merge(java.sql.Connection connection) throws Exception {
                        connection.createStatement().execute(
                            "MERGE INTO APP.ORDERS o USING APP.ORDERS_STAGING s ON o.ID=s.ID "
                            + "WHEN MATCHED THEN UPDATE SET STATUS='NEW'");
                    }
                }
                """, StandardCharsets.UTF_8);

        Db2LineageSummary summary =
                new Db2LineageService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.javaFiles());
        assertTrue(summary.queryFacts() >= 5);
        assertTrue(summary.dynamicQueries() >= 1);
        assertTrue(summary.crudFacts() >= 4);
        assertEquals(0, summary.parseFailures());

        String jsonl = Files.readString(
                tempDir.resolve("output/java.db2-lineage.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"jdbcType\":\"PreparedStatement\""));
        assertTrue(jsonl.contains("\"jdbcType\":\"CallableStatement\""));
        assertTrue(jsonl.contains("\"operation\":\"UPDATE\""));
        assertTrue(jsonl.contains("\"operation\":\"MERGE\""));
        assertTrue(jsonl.contains("\"dynamic\":true"));
        assertTrue(jsonl.contains("FETCH FIRST N ROWS ONLY"));
        assertTrue(jsonl.contains("WITH UR"));
    }

    @Test
    void parsesSqlFileIncludingCallWithUrValuesAndMerge() throws Exception {
        Path source = tempDir.resolve("sql");
        Files.createDirectories(source);
        Files.writeString(source.resolve("queries.sql"),
                """
                SELECT ID FROM APP.CUSTOMERS WITH UR;
                VALUES 1, 2;
                MERGE INTO APP.CUSTOMERS c USING APP.STAGING s ON c.ID=s.ID
                  WHEN MATCHED THEN UPDATE SET STATUS='NEW';
                CALL APP.SYNC_CUSTOMER(?);
                """, StandardCharsets.UTF_8);

        Db2LineageSummary summary =
                new Db2LineageService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.sqlFiles());
        assertTrue(summary.queryFacts() >= 4);
        assertTrue(summary.crudFacts() >= 2);
        String jsonl = Files.readString(
                tempDir.resolve("output/sql.db2-lineage.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"operation\":\"VALUES\""));
        assertTrue(jsonl.contains("\"operation\":\"MERGE\""));
        assertTrue(jsonl.contains("\"operation\":\"CALL\""));
        assertTrue(jsonl.contains("APP.SYNC_CUSTOMER"));
    }

    @Test
    void rerunIsIncrementalAndChangedJavaIsReparsed() throws Exception {
        Path source = tempDir.resolve("java");
        Files.createDirectories(source);
        Path javaFile = source.resolve("Dao.java");
        Files.writeString(javaFile,
                "public class Dao { void x(java.sql.Connection c) throws Exception "
                        + "{ c.createStatement().executeQuery(\"SELECT * FROM APP.ONE\"); }}",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        Db2LineageService service = new Db2LineageService();

        Db2LineageSummary first = service.discover(source, output);
        Db2LineageSummary second = service.discover(source, output);
        assertEquals(1, first.queryFacts());
        assertEquals(1, second.unchangedFiles());
        assertEquals(1, second.queryFacts());

        Files.writeString(javaFile,
                "public class Dao { void x(java.sql.Connection c) throws Exception "
                        + "{ c.createStatement().execute(\"DELETE FROM APP.ONE\"); }}",
                StandardCharsets.UTF_8);
        Db2LineageSummary changed = service.discover(source, output);
        assertEquals(1, changed.queryFacts());
        assertEquals(1, changed.crudFacts());
    }
}

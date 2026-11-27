package com.enterprise.legacy.pipeline.db2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Db2DiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesDb2lookTablesViewsAliasesTriggersIndexesAndRoutines() throws Exception {
        Path source = tempDir.resolve("db2");
        Files.createDirectories(source);
        Files.writeString(source.resolve("schema.ddl"),
                """
                CREATE TABLE APP.CUSTOMER (
                    ID INTEGER NOT NULL,
                    STATUS VARCHAR(20) DEFAULT 'OPEN',
                    CONSTRAINT PK_CUSTOMER PRIMARY KEY (ID)
                );
                CREATE TABLE APP.ORDER (
                    ID INTEGER NOT NULL,
                    CUSTOMER_ID INTEGER,
                    PRIMARY KEY (ID)
                );
                CREATE VIEW APP.OPEN_CUSTOMERS AS
                    SELECT ID, STATUS FROM APP.CUSTOMER WHERE STATUS='OPEN';
                CREATE ALIAS APP.CUST FOR APP.CUSTOMER;
                CREATE UNIQUE INDEX APP.IX_CUSTOMER_ID ON APP.CUSTOMER (ID);
                CREATE TRIGGER APP.TR_CUSTOMER
                    AFTER UPDATE ON APP.CUSTOMER
                    BEGIN
                        INSERT INTO APP.AUDIT (CUSTOMER_ID) VALUES (OLD.ID);
                    END;
                CREATE PROCEDURE APP.SYNC_CUSTOMER(IN P_ID INTEGER)
                    BEGIN
                        SELECT * FROM APP.CUSTOMER WHERE ID=P_ID WITH UR;
                    END;
                CREATE FUNCTION APP.COUNT_CUSTOMERS()
                    RETURNS INTEGER
                    BEGIN
                        SELECT COUNT(*) FROM APP.CUSTOMER;
                    END;
                """, StandardCharsets.UTF_8);

        Db2DiscoverySummary summary =
                new Db2DiscoveryService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.ddlFiles());
        assertEquals(2, summary.tables());
        assertEquals(1, summary.views());
        assertEquals(1, summary.aliases());
        assertEquals(1, summary.triggers());
        assertEquals(1, summary.procedures());
        assertEquals(1, summary.functions());
        assertEquals(1, summary.indexes());

        String jsonl = Files.readString(
                tempDir.resolve("output/db2.db2-facts.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"TABLE\""));
        assertTrue(jsonl.contains("\"objectName\":\"CUSTOMER\""));
        assertTrue(jsonl.contains("\"kind\":\"VIEW\""));
        assertTrue(jsonl.contains("\"kind\":\"ALIAS\""));
        assertTrue(jsonl.contains("\"kind\":\"TRIGGER\""));
        assertTrue(jsonl.contains("\"kind\":\"PROCEDURE\""));
        assertTrue(jsonl.contains("\"kind\":\"FUNCTION\""));
    }

    @Test
    void rerunIsIncrementalAndChangedDdlIsReparsed() throws Exception {
        Path source = tempDir.resolve("db2");
        Files.createDirectories(source);
        Path ddl = source.resolve("schema.sql");
        Files.writeString(ddl,
                "CREATE TABLE APP.ONE (ID INTEGER NOT NULL);",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        Db2DiscoveryService service = new Db2DiscoveryService();

        Db2DiscoverySummary first = service.discover(source, output);
        Db2DiscoverySummary second = service.discover(source, output);
        assertEquals(1, first.tables());
        assertEquals(1, second.unchangedFiles());
        assertEquals(1, second.tables());

        Files.writeString(ddl,
                "CREATE TABLE APP.TWO (ID INTEGER NOT NULL);",
                StandardCharsets.UTF_8);
        Db2DiscoverySummary changed = service.discover(source, output);
        assertEquals(1, changed.tables());
    }

    @Test
    void extractsColumnsAndDb2Dependencies() {
        Db2DiscoveryService service = new Db2DiscoveryService();
        String ddl = """
                CREATE TABLE APP.ORDER (
                    ID INTEGER NOT NULL,
                    STATUS VARCHAR(20) DEFAULT 'OPEN'
                );
                """;

        List<Db2ObjectFact> objects = service.parseDb2look(ddl, "schema.ddl");

        assertEquals(1, objects.size());
        assertEquals("ORDER", objects.getFirst().objectName());
        assertEquals(2, objects.getFirst().columns().size());
        assertEquals("ID", objects.getFirst().columns().getFirst().name());
        assertTrue(objects.getFirst().columns().getFirst().nullable() == false);
    }
}

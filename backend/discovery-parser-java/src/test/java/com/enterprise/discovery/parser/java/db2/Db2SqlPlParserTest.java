package com.enterprise.discovery.parser.java.db2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class Db2SqlPlParserTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesDb2LookObjectsAndSqlPlRoutines() throws Exception {
        Path root = tempDir.resolve("db2");
        Files.createDirectories(root);
        Files.writeString(root.resolve("schema.ddl"),
                """
                CREATE TABLE APP.CUSTOMER (
                    ID INTEGER NOT NULL,
                    STATUS VARCHAR(20) DEFAULT 'OPEN',
                    PRIMARY KEY (ID)
                );
                CREATE VIEW APP.OPEN_CUSTOMERS AS
                    SELECT ID, STATUS FROM APP.CUSTOMER WHERE STATUS='OPEN';
                CREATE ALIAS APP.CUST FOR APP.CUSTOMER;
                CREATE UNIQUE INDEX APP.IX_CUSTOMER_ID ON APP.CUSTOMER (ID);
                CREATE TRIGGER APP.TR_CUSTOMER AFTER UPDATE ON APP.CUSTOMER
                    BEGIN ATOMIC UPDATE APP.CUSTOMER SET STATUS='CHANGED'; END;
                CREATE PROCEDURE APP.SYNC_CUSTOMER(IN P_ID INTEGER)
                    BEGIN SELECT * FROM APP.CUSTOMER WHERE ID=P_ID WITH UR; END;
                CREATE FUNCTION APP.COUNT_CUSTOMERS()
                    RETURNS INTEGER
                    BEGIN SELECT COUNT(*) FROM APP.CUSTOMER; END;
                """, StandardCharsets.UTF_8);

        Db2DiscoverySummary summary =
                new Db2SqlPlParser().parseBatch(List.of(root.resolve("schema.ddl")),
                        root, tempDir.resolve("db2-output.jsonl"));

        assertEquals(1, summary.ddlFiles());
        assertEquals(1, summary.tables());
        assertEquals(1, summary.views());
        assertEquals(1, summary.aliases());
        assertEquals(1, summary.triggers());
        assertEquals(1, summary.procedures());
        assertEquals(1, summary.functions());
        assertEquals(1, summary.indexes());
        assertEquals(0, summary.parseFailures());

        String jsonl = Files.readString(tempDir.resolve("db2-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"objectKind\":\"TABLE\""));
        assertTrue(jsonl.contains("\"objectName\":\"CUSTOMER\""));
        assertTrue(jsonl.contains("\"objectKind\":\"PROCEDURE\""));
        assertTrue(jsonl.contains("\"objectKind\":\"FUNCTION\""));
    }
}

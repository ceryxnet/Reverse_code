package com.enterprise.discovery.db2.offline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.discovery.db2.model.Db2DiscoverySummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class Db2DdlDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesDb2lookTablesViewTriggerForeignKeyAndProcedure() throws Exception {
        Path root = tempDir.resolve("db2look");
        Files.createDirectories(root);
        Files.writeString(root.resolve("schema.sql"),
                """
                CREATE TABLE APP.CLIENTI (
                    ID_CLIENTE INTEGER NOT NULL,
                    STATO VARCHAR(20),
                    PRIMARY KEY (ID_CLIENTE)
                );
                CREATE TABLE APP.ORDINI (
                    ID_ORDINE INTEGER NOT NULL,
                    ID_CLIENTE INTEGER NOT NULL,
                    TOTALE DECIMAL(12,2),
                    PRIMARY KEY (ID_ORDINE)
                );
                ALTER TABLE APP.ORDINI
                  ADD CONSTRAINT FK_ORDINI_CLIENTE
                  FOREIGN KEY (ID_CLIENTE)
                  REFERENCES APP.CLIENTI (ID_CLIENTE);
                CREATE VIEW APP.V_ORDINI_ATTIVI AS
                    SELECT O.ID_ORDINE, O.TOTALE
                    FROM APP.ORDINI O
                    WHERE O.TOTALE > 0;
                CREATE TRIGGER APP.TR_ORDINI_UPDATE
                    AFTER UPDATE ON APP.ORDINI
                    BEGIN ATOMIC
                        UPDATE APP.CLIENTI SET STATO='UPDATED';
                    END;
                CREATE PROCEDURE APP.CALCOLA_FIDO(
                    IN P_ID_CLIENTE INTEGER,
                    OUT P_FIDO DECIMAL(12,2))
                    BEGIN
                        SELECT TOTALE INTO P_FIDO
                        FROM APP.ORDINI
                        WHERE ID_CLIENTE=P_ID_CLIENTE
                        WITH UR;
                        UPDATE APP.CLIENTI SET STATO='CALCULATED'
                        WHERE ID_CLIENTE=P_ID_CLIENTE;
                    END;
                """, StandardCharsets.UTF_8);

        Db2DiscoverySummary summary =
                new Db2DdlDiscoveryService().discover(root,
                        tempDir.resolve("db2_catalog.jsonl"));

        assertEquals("OFFLINE_DDL", summary.mode());
        assertEquals(1, summary.sqlFiles());
        assertEquals(2, summary.tables());
        assertEquals(1, summary.foreignKeys());
        assertEquals(1, summary.views());
        assertEquals(1, summary.triggers());
        assertEquals(1, summary.procedures());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("db2_catalog.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"objectKind\":\"TABLE\""));
        assertTrue(jsonl.contains("\"objectName\":\"CLIENTI\""));
        assertTrue(jsonl.contains("\"objectKind\":\"FOREIGN_KEY\""));
        assertTrue(jsonl.contains("\"objectKind\":\"VIEW\""));
        assertTrue(jsonl.contains("\"objectKind\":\"TRIGGER\""));
        assertTrue(jsonl.contains("\"objectKind\":\"PROCEDURE\""));
    }

    @Test
    void extractsInOutParametersAndDb2Types() throws Exception {
        Db2DdlDiscoveryService service = new Db2DdlDiscoveryService();
        var objects = service.parseObjects(
                """
                CREATE PROCEDURE APP.TEST_PROC(
                    IN P_ID INTEGER,
                    OUT P_NAME VARCHAR(100),
                    INOUT P_DATE TIMESTAMP)
                    BEGIN
                        SELECT STATO INTO P_NAME FROM APP.CLIENTI WHERE ID_CLIENTE=P_ID;
                        UPDATE APP.ORDINI SET TOTALE=0;
                    END;
                """,
                "schema.sql",
                "test-sha");

        assertEquals(1, objects.size());
        assertEquals("PROCEDURE", objects.getFirst().kind());
        assertEquals(3, objects.getFirst().parameters().size());
        assertTrue(objects.getFirst().references().contains("APP.CLIENTI"));
        assertTrue(objects.getFirst().references().contains("APP.ORDINI"));
    }
}

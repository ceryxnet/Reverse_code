package com.enterprise.discovery.rag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class StructuralChunkerTest {
    @Test
    void preservesJavaAndDb2StructuralBoundaries() {
        StructuralChunker chunker = new StructuralChunker();
        var javaChunk = chunker.chunkJavaMethod(
                "OrderService.java", "calculate", 10, 40,
                "public void calculate() { /* complete method */ }");
        var db2Chunk = chunker.chunkDb2Procedure(
                "procedures.sql", "APP.PROC_UPDATE", 1, 80,
                "CREATE PROCEDURE APP.PROC_UPDATE(...) BEGIN END;");

        assertEquals(1, javaChunk.size());
        assertEquals("JAVA_METHOD", javaChunk.getFirst().kind());
        assertEquals(10, javaChunk.getFirst().startLine());
        assertEquals(40, javaChunk.getFirst().endLine());
        assertEquals("DB2_PROCEDURE", db2Chunk.getFirst().kind());
        assertNotEquals(javaChunk.getFirst().chunkId(), db2Chunk.getFirst().chunkId());
    }
}

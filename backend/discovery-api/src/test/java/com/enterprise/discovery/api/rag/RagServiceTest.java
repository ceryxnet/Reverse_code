package com.enterprise.discovery.api.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class RagServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void returnsEvidenceAndCitations() throws Exception {
        Files.writeString(tempDir.resolve("facts.jsonl"),
                """
                {"kind":"BUSINESS_RULE","ruleId":"RULE-1","name":"Credit limit required","sourceFile":"OrderService.java","evidence":["APP.ORDERS"]}
                {"kind":"DB2_QUERY","declaringType":"com.example.OrderService","declaringMethod":"submitOrder","line":42,"sourceFile":"OrderDao.java","tables":["APP.ORDERS"]}
                """, StandardCharsets.UTF_8);
        RagService service = new RagService(tempDir.toString());
        RagResponse result = service.query("credit limit orders", 5);
        assertTrue(result.score() > 0);
        assertTrue(result.answer().contains("Evidence match"));
        assertFalse(result.citations().isEmpty());
        assertFalse(result.matchedFacts().isEmpty());
    }

    @Test
    void noMatchReturnsExplicitAnswer() throws Exception {
        Files.writeString(tempDir.resolve("facts.jsonl"),
                "{\"kind\":\"JSP\",\"sourceFile\":\"one.jsp\"}\n",
                StandardCharsets.UTF_8);
        RagResponse result = new RagService(tempDir.toString())
                .query("quantum unrelated", 5);
        assertEquals(0, result.score());
        assertTrue(result.answer().contains("No evidence"));
        assertTrue(result.citations().isEmpty());
    }

    @Test
    void rejectsBlankQuery() {
        RagService service = new RagService(tempDir.toString());
        assertThrows(IllegalArgumentException.class,
                () -> service.query("   ", 5));
    }
}

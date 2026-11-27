package com.enterprise.legacy.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RagServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void returnsCitedBusinessRuleAndDb2Evidence() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                """
                {"kind":"BUSINESS_RULE","id":"RULE-1","name":"Credit limit required","sourceFile":"OrderService.java","evidence":["APP.ORDERS"]}
                {"kind":"DB2_QUERY","declaringType":"com.example.OrderService","declaringMethod":"submitOrder","line":42,"operation":"UPDATE","tables":["APP.ORDERS"],"sourceFile":"OrderDao.java"}
                {"kind":"JSP","sourceFile":"orders.jsp","title":"Orders"}
                """, StandardCharsets.UTF_8);

        RagResult result = new RagService().query(input, "credit limit orders", 5);

        assertTrue(result.score() > 0);
        assertFalse(result.matchedFacts().isEmpty());
        assertFalse(result.citations().isEmpty());
        assertTrue(result.answer().contains("credit limit"));
        assertTrue(result.citations().stream()
                .anyMatch(citation -> "RULE-1".equals(citation.businessRuleId())
                        || "APP.ORDERS".equals(citation.db2Object())
                        || "OrderService.java".equals(citation.sourceFile())
                        || "OrderDao.java".equals(citation.sourceFile())));
    }

    @Test
    void noMatchReturnsExplicitNotFoundAnswer() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                "{\"kind\":\"JSP\",\"sourceFile\":\"one.jsp\",\"title\":\"One\"}\n",
                StandardCharsets.UTF_8);

        RagResult result = new RagService().query(input, "unrelated quantum topic", 5);

        assertEquals(0, result.score());
        assertTrue(result.answer().contains("No evidence"));
        assertTrue(result.citations().isEmpty());
    }

    @Test
    void rejectsBlankQueryAndMissingInput() {
        RagService service = new RagService();
        assertThrows(IllegalArgumentException.class,
                () -> service.query(tempDir, "", 5));
        assertThrows(IllegalArgumentException.class,
                () -> service.query(tempDir.resolve("missing"), "orders", 5));
    }
}

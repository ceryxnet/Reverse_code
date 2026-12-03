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

    @Test
    void prioritizesDirectDatabaseEvidenceOverLongAgnosticFacts() throws Exception {
        Files.writeString(tempDir.resolve("facts.jsonl"),
                """
                {"kind":"AGNOSTIC_CONCEPT","name":"End User","description":"ICSR1I02 appears inside a very long business evidence catalog repeat repeat repeat repeat repeat repeat repeat repeat repeat repeat","evidenceRefs":["LegacySource.java"]}
                {"kind":"DB2_QUERY","sourceFile":"OrderDao.java","declaringType":"com.example.OrderDao","declaringMethod":"load","line":42,"sqlText":"SELECT * FROM ICSR1I02","tables":["ICSR1I02"]}
                """, StandardCharsets.UTF_8);
        RagService service = new RagService(tempDir.toString());

        RagResponse response = service.query("ICSR1I02", 2);

        assertTrue(response.matchedFacts().getFirst().contains("DB2_QUERY"));
        assertFalse(response.citations().isEmpty());
        assertEquals("OrderDao.java",
                response.citations().getFirst().sourceFile());
    }

    @Test
    void paginatesAdditionalRagMatches() throws Exception {
        StringBuilder facts = new StringBuilder();
        for (int index = 0; index < 8; index++) {
            facts.append("{\"kind\":\"DB2_QUERY\",\"sourceFile\":\"Query")
                    .append(index).append(".java\",\"tables\":[\"ICSR1I02\"],")
                    .append("\"declaringMethod\":\"query").append(index)
                    .append("\",\"line\":").append(index + 1).append("}\n");
        }
        Files.writeString(tempDir.resolve("facts.jsonl"), facts,
                StandardCharsets.UTF_8);
        RagService service = new RagService(tempDir.toString());

        RagResponse first = service.query("ICSR1I02", 5, 0);
        RagResponse second = service.query("ICSR1I02", 5, 5);

        assertEquals(8, first.total());
        assertEquals(5, first.matchedFacts().size());
        assertEquals(3, second.matchedFacts().size());
        assertEquals(5, second.offset());
    }

    @Test
    void limitsSearchToSelectedRepository() throws Exception {
        Path alpha = Files.createDirectories(tempDir.resolve("alpha_DISCOVER"));
        Path beta = Files.createDirectories(tempDir.resolve("beta_DISCOVER"));
        Files.writeString(alpha.resolve("facts.jsonl"),
                "{\"kind\":\"DB2_QUERY\",\"sourceFile\":\"Alpha.java\",\"sqlText\":\"ALPHA_TABLE\"}\n");
        Files.writeString(beta.resolve("facts.jsonl"),
                "{\"kind\":\"DB2_QUERY\",\"sourceFile\":\"Beta.java\",\"sqlText\":\"BETA_TABLE\"}\n");
        RagService service = new RagService(tempDir.toString());

        RagResponse result = service.query("ALPHA_TABLE", "beta", 5, 0);

        assertEquals(0, result.total());
        assertTrue(result.matchedFacts().isEmpty());
    }
}

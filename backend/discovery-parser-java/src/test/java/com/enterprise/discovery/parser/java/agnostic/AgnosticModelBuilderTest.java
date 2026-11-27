package com.enterprise.discovery.parser.java.agnostic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class AgnosticModelBuilderTest {
    @TempDir
    Path tempDir;

    @Test
    void createsPureModelAndPreservesBidirectionalLinks() throws Exception {
        Path input = tempDir.resolve("business");
        Files.createDirectories(input);
        Files.writeString(input.resolve("business.jsonl"),
                """
                {"kind":"BUSINESS_CONCEPT","conceptKind":"BUSINESS_SERVICE","name":"Submit Order","functionalArea":"Orders","description":"Submit order","actors":["End User"],"evidenceRefs":["OrderService.java"]}
                {"kind":"BUSINESS_CONCEPT","conceptKind":"BUSINESS_RULE","name":"Credit limit required","functionalArea":"Payments","description":"Payment authorization","actors":["System"],"evidenceRefs":["PaymentService.java","APP.ORDERS"]}
                {"kind":"BUSINESS_CONCEPT","conceptKind":"PROCESS","name":"Authorize Payment","functionalArea":"Payments","description":"Authorize payment","actors":["Customer"],"evidenceRefs":["PaymentService.java"]}
                """, StandardCharsets.UTF_8);

        AgnosticModelSummary summary =
                new AgnosticModelBuilder().build(input,
                        tempDir.resolve("agnostic.jsonl"));

        assertEquals(3, summary.businessFacts());
        assertTrue(summary.services() >= 1);
        assertTrue(summary.processes() >= 1);
        assertTrue(summary.rules() >= 1);
        assertTrue(summary.actors() >= 1);
        assertTrue(summary.entities() >= 1);
        assertTrue(summary.events() >= 1);
        assertTrue(summary.commands() >= 1);
        assertTrue(summary.policies() >= 0);
        assertEquals(0, summary.leakageMatches());
        assertTrue(summary.bidirectionalLinks() >= 2);
        String jsonl = Files.readString(tempDir.resolve("agnostic.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"AGNOSTIC_CONCEPT\""));
        assertTrue(jsonl.contains("\"legacyLinks\""));
        assertTrue(jsonl.contains("evidenceRefs"));
    }
}

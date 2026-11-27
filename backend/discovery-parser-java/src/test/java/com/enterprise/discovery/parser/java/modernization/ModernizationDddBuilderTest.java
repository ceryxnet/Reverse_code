package com.enterprise.discovery.parser.java.modernization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class ModernizationDddBuilderTest {
    @TempDir
    Path tempDir;

    @Test
    void buildsContextsAggregatesEventsAndContracts() throws Exception {
        Path input = tempDir.resolve("agnostic");
        Files.createDirectories(input);
        Files.writeString(input.resolve("model.jsonl"),
                """
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"ENTITY","name":"Order","area":"Orders","description":"Order entity","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"BUSINESS_SERVICE","name":"Submit Order","area":"Orders","description":"Submit order","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"EVENT","name":"Order Submitted","area":"Orders","description":"Order submitted","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"ENTITY","name":"Payment","area":"Payments","description":"Payment entity","evidenceRefs":["PaymentService.java"],"legacyLinks":["com.example.PaymentService"]}
                """, StandardCharsets.UTF_8);

        ModernizationSummary summary =
                new ModernizationDddBuilder().build(input,
                        tempDir.resolve("modernization"));

        assertEquals(4, summary.inputFacts());
        assertTrue(summary.boundedContexts() >= 2);
        assertTrue(summary.aggregates() >= 2);
        assertEquals(1, summary.domainEvents());
        assertTrue(summary.candidateServices() >= 1);
        assertEquals(1, summary.openApiDrafts());
        assertEquals(1, summary.asyncApiDrafts());
        assertTrue(Files.exists(tempDir.resolve("modernization/openapi.yaml")));
        assertTrue(Files.exists(tempDir.resolve("modernization/asyncapi.yaml")));
        assertTrue(Files.exists(tempDir.resolve("modernization/ddd-modernization.jsonl")));
        String ddd = Files.readString(
                tempDir.resolve("modernization/ddd-modernization.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(ddd.contains("\"dddKind\":\"BOUNDED_CONTEXT\""));
        assertTrue(ddd.contains("\"dddKind\":\"AGGREGATE\""));
        assertTrue(ddd.contains("\"dddKind\":\"DOMAIN_EVENT\""));
    }
}

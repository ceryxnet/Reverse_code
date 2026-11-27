package com.enterprise.legacy.pipeline.modernization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModernizationDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void createsDddContextsAggregatesEventsAndApiDrafts() throws Exception {
        Path input = tempDir.resolve("agnostic");
        Files.createDirectories(input);
        Files.writeString(input.resolve("model.jsonl"),
                """
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"ENTITY","name":"Order","area":"Orders","description":"Order entity","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"BUSINESS_SERVICE","name":"Submit Order","area":"Orders","description":"Order service","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"COMMAND","name":"Submit Order","area":"Orders","description":"Submit order command","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"EVENT","name":"Order Submitted","area":"Orders","description":"Order was submitted","evidenceRefs":["OrderService.java"],"legacyLinks":["com.example.OrderService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"ENTITY","name":"Payment","area":"Payments","description":"Payment entity","evidenceRefs":["PaymentService.java"],"legacyLinks":["com.example.PaymentService"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"PROCESS","name":"Authorize Payment","area":"Payments","description":"Authorize payment process","evidenceRefs":["PaymentService.java"],"legacyLinks":["com.example.PaymentService"]}
                """, StandardCharsets.UTF_8);

        ModernizationSummary summary =
                new ModernizationDiscoveryService().discover(input, tempDir.resolve("output"));

        assertTrue(summary.boundedContexts() >= 2);
        assertTrue(summary.aggregates() >= 2);
        assertEquals(1, summary.domainEvents());
        assertTrue(summary.contextRelationships() >= 1);
        assertTrue(summary.candidateServices() >= 2);
        assertEquals(1, summary.openApiDrafts());
        assertEquals(1, summary.asyncApiDrafts());
        assertTrue(summary.evidenceLinks() >= 6);

        String ddd = Files.readString(
                tempDir.resolve("output/agnostic.ddd-modernization.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(ddd.contains("\"dddKind\":\"BOUNDED_CONTEXT\""));
        assertTrue(ddd.contains("\"dddKind\":\"AGGREGATE\""));
        assertTrue(ddd.contains("\"dddKind\":\"DOMAIN_EVENT\""));
        assertTrue(ddd.contains("\"dddKind\":\"CANDIDATE_SERVICE\""));

        String openApi = Files.readString(
                tempDir.resolve("output/agnostic.openapi.yaml"),
                StandardCharsets.UTF_8);
        String asyncApi = Files.readString(
                tempDir.resolve("output/agnostic.asyncapi.yaml"),
                StandardCharsets.UTF_8);
        assertTrue(openApi.contains("openapi: 3.1.0"));
        assertTrue(openApi.contains("  /"));
        assertTrue(asyncApi.contains("asyncapi: 3.0.0"));
        assertTrue(asyncApi.contains("Order"));
    }

    @Test
    void rerunUsesCheckpointAndKeepsCounts() throws Exception {
        Path input = tempDir.resolve("agnostic");
        Files.createDirectories(input);
        Files.writeString(input.resolve("model.jsonl"),
                """
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"ENTITY","name":"Account","area":"Accounts","description":"Account","evidenceRefs":["Account.java"],"legacyLinks":["AccountBean"]}
                {"kind":"AGNOSTIC_CONCEPT","conceptKind":"PROCESS","name":"Open Account","area":"Accounts","description":"Open account","evidenceRefs":["Account.java"],"legacyLinks":["AccountBean"]}
                """, StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        ModernizationDiscoveryService service = new ModernizationDiscoveryService();

        ModernizationSummary first = service.discover(input, output);
        ModernizationSummary second = service.discover(input, output);

        assertTrue(first.boundedContexts() >= 1);
        assertEquals(1, second.unchangedRuns());
        assertEquals(first.boundedContexts(), second.boundedContexts());
    }
}

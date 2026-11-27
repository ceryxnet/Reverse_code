package com.enterprise.discovery.parser.java.business;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class BusinessDiscoveryAggregatorTest {
    @TempDir
    Path tempDir;

    @Test
    void aggregatesCapabilitiesUseCasesProcessesRulesAndEvidence() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("semantic-findings.jsonl"),
                """
                {"kind":"SEMANTIC_FINDING","status":"SUCCEEDED","sourceFile":"OrderService.java","declaringType":"com.example.OrderService","methodName":"submitOrder","response":"Rule: Credit limit required"}
                {"kind":"SEMANTIC_FINDING","status":"SUCCEEDED","sourceFile":"PaymentService.java","declaringType":"com.example.PaymentService","methodName":"authorizePayment","response":"Validation: Authorization required"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("e2e-output.jsonl"),
                """
                {"kind":"E2E_FLOW","strutsAction":"/orders","physicalObject":"APP.ORDERS","operation":"UPDATE","sourceRefs":["orders.jsp","OrderService.java","APP.ORDERS"]}
                """, StandardCharsets.UTF_8);

        BusinessDiscoverySummary summary =
                new BusinessDiscoveryAggregator().aggregate(
                        input, tempDir.resolve("business-output.jsonl"));

        assertEquals(2, summary.semanticFacts());
        assertEquals(1, summary.flowFacts());
        assertTrue(summary.functionalAreas() >= 2);
        assertTrue(summary.capabilities() >= 2);
        assertTrue(summary.useCases() >= 1);
        assertTrue(summary.processes() >= 1);
        assertTrue(summary.rules() >= 1);
        assertTrue(summary.evidenceLinks() >= 3);
        String jsonl = Files.readString(tempDir.resolve("business-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"BUSINESS_CONCEPT\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"BUSINESS_RULE\""));
    }
}

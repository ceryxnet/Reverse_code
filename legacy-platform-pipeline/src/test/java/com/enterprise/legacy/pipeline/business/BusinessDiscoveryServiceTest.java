package com.enterprise.legacy.pipeline.business;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BusinessDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void aggregatesAreasCapabilitiesUseCasesProcessesAndRules() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("semantic-findings.jsonl"),
                """
                {"promptKey":"p1","sourceFile":"OrderService.java","declaringType":"com.example.OrderService","methodName":"submitOrder","status":"SUCCEEDED","response":"Rule: Order total must not exceed credit limit"}
                {"promptKey":"p2","sourceFile":"PaymentService.java","declaringType":"com.example.PaymentService","methodName":"authorizePayment","status":"SUCCEEDED","response":"Validation: Authorization is required for payments"}
                {"promptKey":"p3","sourceFile":"Logger.java","declaringType":"com.example.Logger","methodName":"log","status":"FAILED","response":"not business"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("pipeline.e2e-flows.jsonl"),
                """
                {"kind":"E2E_FLOW","flowId":"f1","screen":"orders.jsp","strutsAction":"/orders","springBean":"orderService","ejbBean":"OrderBean","daoMethod":"submitOrder","operation":"INSERT","physicalObject":"APP.ORDERS","sourceRefs":["orders.jsp","OrderService.java","APP.ORDERS"]}
                {"kind":"E2E_FLOW","flowId":"f2","screen":"orders.jsp","strutsAction":"/orders","springBean":"orderService","ejbBean":"OrderBean","daoMethod":"submitOrder","operation":"UPDATE","physicalObject":"APP.ORDERS","sourceRefs":["orders.jsp","OrderService.java","APP.ORDERS"]}
                """, StandardCharsets.UTF_8);

        BusinessDiscoverySummary summary =
                new BusinessDiscoveryService().discover(input, tempDir.resolve("output"));

        assertEquals(3, summary.semanticFacts());
        assertEquals(2, summary.flowFacts());
        assertTrue(summary.functionalAreas() >= 2);
        assertTrue(summary.capabilities() >= 3);
        assertTrue(summary.useCases() >= 1);
        assertTrue(summary.processes() >= 2);
        assertTrue(summary.rules() >= 2);
        assertTrue(summary.evidenceLinks() >= 6);

        String catalog = Files.readString(
                tempDir.resolve("output/facts.business-catalog.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(catalog.contains("\"businessKind\":\"FUNCTIONAL_AREA\""));
        assertTrue(catalog.contains("\"businessKind\":\"BUSINESS_CAPABILITY\""));
        assertTrue(catalog.contains("\"businessKind\":\"USE_CASE\""));
        assertTrue(catalog.contains("\"businessKind\":\"PROCESS\""));
        assertTrue(catalog.contains("\"businessKind\":\"BUSINESS_RULE\""));
        assertTrue(catalog.contains("Orders"));
        assertTrue(catalog.contains("Payments"));
    }

    @Test
    void rerunIsCheckpointedAndConceptsAreDeduplicated() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("semantic-findings.jsonl"),
                """
                {"sourceFile":"A.java","declaringType":"com.example.OrderService","methodName":"submitOrder","status":"SUCCEEDED","response":"Rule: Credit limit required"}
                {"sourceFile":"B.java","declaringType":"com.example.OrderService","methodName":"submitOrder","status":"SUCCEEDED","response":"Rule: Credit limit required"}
                """, StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        BusinessDiscoveryService service = new BusinessDiscoveryService();

        BusinessDiscoverySummary first = service.discover(input, output);
        BusinessDiscoverySummary second = service.discover(input, output);

        assertEquals(2, first.semanticFacts());
        assertEquals(1, second.unchangedRuns());
        assertEquals(first.capabilities(), second.capabilities());
        assertEquals(first.rules(), second.rules());

        String catalog = Files.readString(
                output.resolve("facts.business-catalog.jsonl"),
                StandardCharsets.UTF_8);
        long creditRuleCount = catalog.lines()
                .filter(line -> line.contains("Credit Limit Required")).count();
        assertTrue(creditRuleCount <= 1);
    }
}

package com.enterprise.legacy.pipeline.agnostic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgnosticModelServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void createsTechnologyAgnosticModelWithBidirectionalEvidence() throws Exception {
        Path input = tempDir.resolve("business");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.business-catalog.jsonl"),
                """
                {"kind":"BUSINESS_CONCEPT","id":"AREA:Orders","businessKind":"FUNCTIONAL_AREA","name":"Orders","area":"Orders","description":"Functional area","actors":["End User"],"rules":[],"evidence":["OrderService.java"]}
                {"kind":"BUSINESS_CONCEPT","id":"PROCESS:SubmitOrder","businessKind":"PROCESS","name":"Submit Order","area":"Orders","description":"Submit order process","actors":["End User"],"rules":["Credit limit required"],"evidence":["OrderService.java","APP.ORDERS"]}
                {"kind":"BUSINESS_CONCEPT","id":"RULE:CreditLimit","businessKind":"BUSINESS_RULE","name":"Credit limit required","area":"Orders","description":"Payment authorization constraint","actors":["System"],"rules":["Credit limit required"],"evidence":["PaymentService.java"]}
                {"kind":"BUSINESS_CONCEPT","id":"USECASE:SubmitOrder","businessKind":"USE_CASE","name":"Submit Order","area":"Orders","description":"Execute order submission","actors":["End User"],"rules":[],"evidence":["orders.jsp"]}
                """, StandardCharsets.UTF_8);

        AgnosticModelSummary summary =
                new AgnosticModelService().build(input, tempDir.resolve("output"));

        assertEquals(4, summary.businessFacts());
        assertTrue(summary.services() >= 1);
        assertTrue(summary.processes() >= 2);
        assertTrue(summary.rules() >= 1);
        assertTrue(summary.actors() >= 1);
        assertTrue(summary.entities() >= 1);
        assertTrue(summary.events() >= 1);
        assertTrue(summary.commands() >= 1);
        assertTrue(summary.policies() >= 1);
        assertTrue(summary.bidirectionalLinks() >= 2);
        assertEquals(0, summary.leakageMatches());

        String jsonl = Files.readString(
                tempDir.resolve("output/business.technology-agnostic-model.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"AGNOSTIC_CONCEPT\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"BUSINESS_SERVICE\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"PROCESS\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"RULE\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"ACTOR\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"ENTITY\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"EVENT\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"COMMAND\""));
        assertTrue(jsonl.contains("\"conceptKind\":\"POLICY\""));
        assertTrue(jsonl.contains("\"legacyLinks\":["));
    }

    @Test
    void removesJavaDb2AndFrameworkLeakage() throws Exception {
        Path input = tempDir.resolve("business");
        Files.createDirectories(input);
        Files.writeString(input.resolve("catalog.jsonl"),
                """
                {"kind":"BUSINESS_CONCEPT","businessKind":"PROCESS","name":"Spring DB2 JDBC Order Bean","area":"DB2 Orders","description":"EJB Struts JSP process","actors":["End User"],"rules":[],"evidence":["OrderDao.java"]}
                """, StandardCharsets.UTF_8);

        AgnosticModelSummary summary =
                new AgnosticModelService().build(input, tempDir.resolve("output"));
        String jsonl = Files.readString(
                tempDir.resolve("output/business.technology-agnostic-model.jsonl"),
                StandardCharsets.UTF_8);
        assertEquals(0, summary.leakageMatches());
        assertTrue(!jsonl.toLowerCase().contains("\"spring"));
        assertTrue(!jsonl.toLowerCase().contains("\"db2"));
        assertTrue(!jsonl.toLowerCase().contains("\"ejb"));
        assertTrue(!jsonl.toLowerCase().contains("\"struts"));
        assertTrue(!jsonl.toLowerCase().contains("\"jdbc"));
    }

    @Test
    void rerunUsesContentCheckpoint() throws Exception {
        Path input = tempDir.resolve("business");
        Files.createDirectories(input);
        Files.writeString(input.resolve("catalog.jsonl"),
                """
                {"kind":"BUSINESS_CONCEPT","businessKind":"USE_CASE","name":"Submit Payment","area":"Payments","description":"Submit payment","actors":["Customer"],"rules":[],"evidence":["PaymentService.java"]}
                """, StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        AgnosticModelService service = new AgnosticModelService();

        AgnosticModelSummary first = service.build(input, output);
        AgnosticModelSummary second = service.build(input, output);

        assertTrue(first.processes() >= 1);
        assertEquals(1, second.unchangedRuns());
        assertEquals(first.processes(), second.processes());
    }
}

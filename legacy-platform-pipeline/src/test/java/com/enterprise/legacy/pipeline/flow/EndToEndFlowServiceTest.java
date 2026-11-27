package com.enterprise.legacy.pipeline.flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EndToEndFlowServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void correlatesJspStrutsEjbSpringAndDb2Lineage() throws Exception {
        Path input = tempDir.resolve("pipeline-jsonl");
        Files.createDirectories(input);
        Files.writeString(input.resolve("one.web-facts.jsonl"),
                """
                {"kind":"JSP","sourceFile":"WebContent/orders.jsp","actions":["/orders.do"]}
                {"kind":"STRUTS_ACTION","sourceFile":"struts-config.xml","path":"/orders","name":"orderForm","type":"com.example.OrderAction","forwards":[]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("one.ejb-jndi.jsonl"),
                """
                {"kind":"EJB_BEAN","sourceFile":"ejb-jar.xml","ejbName":"OrderBean","ejbVersion":"EJB3","beanKind":"STATELESS","implementation":"com.example.OrderService","jndiNames":["ejb/OrderService"]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("one.spring-facts.jsonl"),
                """
                {"kind":"SPRING_BEAN","sourceFile":"application-context.xml","id":"orderService","className":"com.example.OrderService","refIds":[]}
                {"kind":"SPRING_TRANSACTION","sourceFile":"application-context.xml","kind":"ANNOTATION","target":"com.example.OrderService","methods":["save"],"propagation":"REQUIRES_NEW"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("one.db2-lineage.jsonl"),
                """
                {"kind":"DB2_QUERY","sourceFile":"OrderDao.java","declaringType":"com.example.OrderService","declaringMethod":"save","line":12,"jdbcType":"PreparedStatement","operation":"UPDATE","sql":"UPDATE APP.ORDERS SET STATUS=?","dynamic":false,"tables":["APP.ORDERS"],"storedProcedures":[],"db2Features":["WITH UR"]}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary =
                new EndToEndFlowService().correlate(input, tempDir.resolve("output"));

        assertEquals(1, summary.resolvedVerticalFlows());
        assertTrue(summary.flows() >= 1);
        assertEquals(0, summary.parseFailures());

        String jsonl = Files.readString(
                tempDir.resolve("output/pipeline-jsonl.e2e-flows.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"E2E_FLOW\""));
        assertTrue(jsonl.contains("\"strutsAction\":\"/orders\""));
        assertTrue(jsonl.contains("\"physicalObject\":\"APP.ORDERS\""));
        assertTrue(jsonl.contains("WebContent/orders.jsp"));
        assertTrue(jsonl.contains("ejb-jar.xml"));
        assertTrue(jsonl.contains("APP.ORDERS"));
    }

    @Test
    void rerunWithUnchangedArtifactsUsesCheckpoint() throws Exception {
        Path input = tempDir.resolve("pipeline-jsonl");
        Files.createDirectories(input);
        Files.writeString(input.resolve("web.web-facts.jsonl"),
                """
                {"kind":"JSP","sourceFile":"orders.jsp","actions":["/orders.do"]}
                {"kind":"STRUTS_ACTION","sourceFile":"struts.xml","path":"/orders","name":"orders","type":"com.example.OrdersAction","forwards":[]}
                """, StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        EndToEndFlowService service = new EndToEndFlowService();

        EndToEndFlowSummary first = service.correlate(input, output);
        EndToEndFlowSummary second = service.correlate(input, output);

        assertEquals(1, first.flows());
        assertEquals(1, second.unchangedRuns());
        assertEquals(1, second.flows());
    }

    @Test
    void missingVerticalArtifactsRemainExplicitlyUnresolved() throws Exception {
        Path input = tempDir.resolve("pipeline-jsonl");
        Files.createDirectories(input);
        Files.writeString(input.resolve("web.web-facts.jsonl"),
                """
                {"kind":"JSP","sourceFile":"missing.jsp","actions":[]}
                {"kind":"STRUTS_ACTION","sourceFile":"struts.xml","path":"/missing","name":"missing","type":"","forwards":[]}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary =
                new EndToEndFlowService().correlate(input, tempDir.resolve("output"));

        assertEquals(1, summary.flows());
        assertTrue(summary.unresolvedSteps() >= 4);
        assertEquals(0, summary.resolvedVerticalFlows());
    }
}

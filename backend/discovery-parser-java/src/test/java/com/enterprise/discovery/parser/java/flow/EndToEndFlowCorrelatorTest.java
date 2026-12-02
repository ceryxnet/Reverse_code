package com.enterprise.discovery.parser.java.flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class EndToEndFlowCorrelatorTest {
    @TempDir
    Path tempDir;

    @Test
    void correlatesWebEjbSpringAndDb2Facts() throws Exception {
        Path input = tempDir.resolve("pipeline");
        Files.createDirectories(input);
        Files.writeString(input.resolve("struts-output.jsonl"),
                """
                {"kind":"STRUTS_ACTION","actionPath":"/orders","actionName":"orders","actionType":"com.example.OrderAction","sourceFile":"struts-config.xml","forwards":[]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("ejb-output.jsonl"),
                """
                {"kind":"EJB_BINDING","ejbName":"OrderBean","implementationType":"com.example.OrderService","sourceFile":"ejb-jar.xml"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("spring-output.jsonl"),
                """
                {"kind":"SPRING_BEAN","beanName":"orderService","beanClass":"com.example.OrderService","sourceFile":"application-context.xml"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("db2-lineage-output.jsonl"),
                """
                {"kind":"DB2_QUERY","sourceFile":"OrderDao.java","declaringType":"com.example.OrderService","declaringMethod":"save","jdbcType":"PreparedStatement","operation":"UPDATE","tables":["APP.ORDERS"]}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary =
                new EndToEndFlowCorrelator().correlate(input,
                        tempDir.resolve("enterprise-e2e-output.jsonl"));

        assertEquals(1, summary.webFacts());
        assertEquals(1, summary.ejbFacts());
        assertEquals(1, summary.springFacts());
        assertEquals(1, summary.lineageFacts());
        assertEquals(1, summary.flows());
        assertEquals(1, summary.resolvedFlows());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(
                tempDir.resolve("enterprise-e2e-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"E2E_FLOW\""));
        assertTrue(jsonl.contains("\"physicalObject\":\"APP.ORDERS\""));
    }

    @Test
    void supportsPhase2StrutsFieldNames() throws Exception {
        Path input = tempDir.resolve("phase2");
        Files.createDirectories(input);
        Files.writeString(input.resolve("struts_discovery.jsonl"),
                """
                {"kind":"STRUTS_ACTION","sourceFile":"struts.xml","path":"/orders","name":"orders","type":"com.example.OrderAction"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("ejb_discovery.jsonl"),
                """
                {"kind":"EJB_BEAN","ejbName":"OrderBean","implementationType":"com.example.OrderService","sourceFile":"Order.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("spring_discovery.jsonl"),
                """
                {"kind":"SPRING_BEAN","beanName":"orderService","beanClass":"com.example.OrderService","sourceFile":"Order.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("db2-lineage-output.jsonl"),
                """
                {"kind":"DB2_QUERY","sourceFile":"OrderDao.java","declaringType":"com.example.OrderService","declaringMethod":"save","jdbcType":"SQL_WRAPPER","operation":"UPDATE","tables":["APP.ORDERS"]}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary =
                new EndToEndFlowCorrelator().correlate(input,
                        tempDir.resolve("e2e.jsonl"));

        assertEquals(1, summary.flows());
        assertTrue(Files.readString(tempDir.resolve("e2e.jsonl"))
                .contains("\"strutsAction\":\"/orders\""));
    }

    @Test
    void followsFactoryCreatedBusinessServicesFromCallGraph() throws Exception {
        Path input = tempDir.resolve("factory-flow");
        Files.createDirectories(input);
        Files.writeString(input.resolve("struts-output.jsonl"),
                """
                {"kind":"STRUTS_ACTION","actionPath":"/draftIssueAction","actionName":"draftIssue","actionType":"com.example.DraftIssueAction","sourceFile":"DraftIssueAction.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("ejb-output.jsonl"),
                """
                {"kind":"EJB_BEAN","ejbName":"DraftControllerBean","implementationType":"com.example.DraftControllerBean","sourceFile":"DraftControllerBean.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("spring-output.jsonl"), "",
                StandardCharsets.UTF_8);
        Files.writeString(input.resolve("db2-lineage-output.jsonl"),
                """
                {"kind":"DB2_QUERY","sourceFile":"DraftFunctions.java","declaringType":"com.example.DraftFunctions","declaringMethod":"issue","jdbcType":"SQL_WRAPPER","operation":"UPDATE","tables":["DRAFT"]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("callgraph-output.jsonl"),
                """
                {"kind":"CALL_EDGE","callerType":"com.example.DraftIssueAction","callerMethod":"execute","calleeType":"idraftFactory","calleeMethod":"createDraftBusiness","sourceFile":"DraftIssueAction.java","resolution":"RESOLVED"}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary =
                new EndToEndFlowCorrelator().correlate(input,
                        tempDir.resolve("factory-e2e.jsonl"));

        String jsonl = Files.readString(tempDir.resolve("factory-e2e.jsonl"));
        assertEquals(1, summary.flows());
        assertEquals(1, summary.resolvedFlows(), jsonl);
        assertTrue(jsonl.contains("\"ejbBean\":\"DraftControllerBean\""));
        assertTrue(jsonl.contains("\"daoMethod\":\"issue\""));
        assertTrue(jsonl.contains("\"physicalObject\":\"DRAFT\""));
    }

    @Test
    void emitsOneBranchPerFactoryCreatedService() throws Exception {
        Path input = tempDir.resolve("multi-factory-flow");
        Files.createDirectories(input);
        Files.writeString(input.resolve("struts-output.jsonl"),
                """
                {"kind":"STRUTS_ACTION","actionPath":"/draftIssueAction","actionName":"draftIssue","actionType":"com.example.DraftIssueAction","sourceFile":"DraftIssueAction.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("ejb-output.jsonl"),
                """
                {"kind":"EJB_BEAN","ejbName":"DraftControllerBean","implementationType":"com.example.DraftControllerBean","sourceFile":"DraftControllerBean.java"}
                {"kind":"EJB_BEAN","ejbName":"CIFControllerBean","implementationType":"com.example.CIFControllerBean","sourceFile":"CIFControllerBean.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("spring-output.jsonl"), "",
                StandardCharsets.UTF_8);
        Files.writeString(input.resolve("db2-lineage-output.jsonl"),
                """
                {"kind":"DB2_QUERY","sourceFile":"DraftFunctions.java","declaringType":"com.example.DraftFunctions","declaringMethod":"issue","jdbcType":"SQL_WRAPPER","operation":"UPDATE","tables":["DRAFT"]}
                {"kind":"DB2_QUERY","sourceFile":"CIFBusiness.java","declaringType":"com.example.CIFBusiness","declaringMethod":"read","jdbcType":"SQL_WRAPPER","operation":"SELECT","tables":["CUSTOMER"]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("callgraph-output.jsonl"),
                """
                {"kind":"CALL_EDGE","callerType":"com.example.DraftIssueAction","callerMethod":"execute","calleeMethod":"createDraftBusiness"}
                {"kind":"CALL_EDGE","callerType":"com.example.DraftIssueAction","callerMethod":"execute","calleeMethod":"createCIFBusiness"}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary =
                new EndToEndFlowCorrelator().correlate(input,
                        tempDir.resolve("multi-e2e.jsonl"));

        assertEquals(2, summary.flows());
        assertEquals(2, summary.resolvedFlows());
        String jsonl = Files.readString(tempDir.resolve("multi-e2e.jsonl"));
        assertTrue(jsonl.contains("\"ejbBean\":\"DraftControllerBean\""));
        assertTrue(jsonl.contains("\"ejbBean\":\"CIFControllerBean\""));
    }

    @Test
    void correlatesServletEntryPointThroughBusinessServiceToDb2() throws Exception {
        Path input = tempDir.resolve("servlet-flow");
        Files.createDirectories(input);
        Files.writeString(input.resolve("web-output.jsonl"),
                """
                {"kind":"SERVLET","sourceFile":"web.xml","servletName":"OrderServlet","servletClass":"com.example.OrderServlet","urlPatterns":["/orders"],"declarationType":"WEB_XML"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("ejb-output.jsonl"),
                """
                {"kind":"EJB_BEAN","ejbName":"OrderControllerBean","implementationType":"com.example.OrderControllerBean","sourceFile":"OrderBean.java"}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("spring-output.jsonl"), "",
                StandardCharsets.UTF_8);
        Files.writeString(input.resolve("db2-lineage-output.jsonl"),
                """
                {"kind":"DB2_QUERY","sourceFile":"OrderDao.java","declaringType":"com.example.OrderBusiness","declaringMethod":"save","jdbcType":"SQL_WRAPPER","operation":"UPDATE","tables":["APP.ORDERS"]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("callgraph-output.jsonl"),
                """
                {"kind":"CALL_EDGE","callerType":"com.example.OrderServlet","callerMethod":"doPost","calleeMethod":"createOrderBusiness","resolution":"RESOLVED"}
                """, StandardCharsets.UTF_8);

        EndToEndFlowSummary summary = new EndToEndFlowCorrelator().correlate(
                input, tempDir.resolve("servlet-e2e.jsonl"));

        String jsonl = Files.readString(tempDir.resolve("servlet-e2e.jsonl"));
        assertEquals(1, summary.flows());
        assertEquals(1, summary.resolvedFlows(), jsonl);
        assertTrue(jsonl.contains("\"strutsAction\":\"/orders\""));
        assertTrue(jsonl.contains("\"presentationType\":\"SERVLET\""));
        assertTrue(jsonl.contains("\"servletName\":\"OrderServlet\""));
        assertTrue(jsonl.contains("\"physicalObject\":\"APP.ORDERS\""));
    }
}

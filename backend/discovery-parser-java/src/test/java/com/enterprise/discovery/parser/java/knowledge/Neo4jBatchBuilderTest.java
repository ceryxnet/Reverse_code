package com.enterprise.discovery.parser.java.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class Neo4jBatchBuilderTest {
    @TempDir
    Path tempDir;

    @Test
    void producesNodesRelationshipsAndCypherWithProvenance() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                """
                {"kind":"JSP","sourceFile":"orders.jsp","actionPath":"/orders"}
                {"kind":"STRUTS_ACTION","actionPath":"/orders","sourceFile":"struts.xml"}
                {"kind":"DB2_QUERY","declaringType":"com.example.OrderService","declaringMethod":"save","jdbcType":"PreparedStatement","operation":"UPDATE","tables":["APP.ORDERS"],"sourceFile":"OrderDao.java"}
                {"kind":"E2E_FLOW","flowId":"flow-1","strutsAction":"/orders","physicalObject":"APP.ORDERS","operation":"UPDATE"}
                """, StandardCharsets.UTF_8);

        Neo4jBatchSummary summary =
                new Neo4jBatchBuilder().build(input, tempDir.resolve("graph"));

        assertTrue(summary.nodes() >= 6);
        assertTrue(summary.relationships() >= 4);
        assertEquals(25, summary.constraints());
        assertEquals(0, summary.indexes());
        assertEquals(0, summary.parseFailures());
        assertTrue(Files.exists(tempDir.resolve("graph/neo4j-nodes.jsonl")));
        assertTrue(Files.exists(tempDir.resolve("graph/neo4j-relationships.jsonl")));
        String cypher = Files.readString(
                tempDir.resolve("graph/neo4j-batch.cypher"),
                StandardCharsets.UTF_8);
        assertTrue(cypher.contains("CREATE CONSTRAINT"));
        assertTrue(cypher.contains("MERGE"));
    }

    @Test
    void mapsFullLegacyExecutionPath() throws Exception {
        Path input = tempDir.resolve("path-facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("e2e.jsonl"),
                """
                {"kind":"JSP","sourceFile":"orders.jsp","forms":["/orders.do"]}
                {"kind":"STRUTS_ACTION","actionPath":"/orders","actionType":"com.example.OrderAction","sourceFile":"struts.xml"}
                {"kind":"EJB_BEAN","ejbName":"OrderBean","implementationType":"com.example.OrderService","sourceFile":"OrderBean.java"}
                {"kind":"SPRING_BEAN","beanName":"orderDelegate","beanClass":"com.example.OrderDelegate","sourceFile":"spring.xml"}
                {"kind":"DB2_QUERY","declaringType":"com.example.OrderDao","declaringMethod":"save","operation":"UPDATE","tables":["APP.ORDERS"],"sourceFile":"OrderDao.java"}
                {"kind":"CALL_EDGE","callerType":"com.example.OrderAction","callerMethod":"execute","calleeType":"orderDelegate","calleeMethod":"save","resolution":"RESOLVED","sourceFile":"OrderAction.java"}
                {"kind":"E2E_FLOW","flowId":"order-flow","strutsAction":"/orders","actionType":"com.example.OrderAction","ejbBean":"OrderBean","springBean":"orderDelegate","daoMethod":"save","operation":"UPDATE","physicalObject":"APP.ORDERS"}
                """, StandardCharsets.UTF_8);

        new Neo4jBatchBuilder().build(input, tempDir.resolve("path-graph"));
        String nodes = Files.readString(tempDir.resolve("path-graph/neo4j-nodes.jsonl"));
        String relationships = Files.readString(
                tempDir.resolve("path-graph/neo4j-relationships.jsonl"));

        assertTrue(nodes.contains("\"label\":\"Screen\""));
        assertTrue(nodes.contains("\"label\":\"StrutsAction\""));
        assertTrue(nodes.contains("\"label\":\"EjbBean\""));
        assertTrue(nodes.contains("\"label\":\"SpringBean\""));
        assertTrue(nodes.contains("\"label\":\"DB2Table\""));
        assertTrue(nodes.contains("\"label\":\"Class\""));
        assertTrue(nodes.contains("\"label\":\"Package\""));
        assertTrue(relationships.contains("\"type\":\"ROUTES_TO\""));
        assertTrue(relationships.contains("\"type\":\"TRIGGERS_FLOW\""));
        assertTrue(relationships.contains("\"type\":\"INVOKES_EJB\""));
        assertTrue(relationships.contains("\"type\":\"INVOKES_SPRING\""));
        assertTrue(relationships.contains("\"type\":\"EXECUTES_METHOD\""));
        assertTrue(relationships.contains("\"type\":\"ACCESSES_DB2\""));
        assertTrue(relationships.contains("\"type\":\"IMPLEMENTED_BY\""));
        assertTrue(relationships.contains(
                "\"start\":\"class:com.example.OrderAction\""));
        assertTrue(relationships.contains(
                "\"end\":\"method:com.example.OrderAction.save\""));
    }

    @Test
    void doesNotReadItsOwnPreviousOutput() throws Exception {
        Path input = tempDir.resolve("rerun-input");
        Path output = input.resolve("graph");
        Files.createDirectories(output);
        Files.writeString(input.resolve("source.jsonl"),
                "{\"kind\":\"JSP\",\"sourceFile\":\"screen.jsp\"}\n",
                StandardCharsets.UTF_8);
        Files.writeString(output.resolve("previous.jsonl"),
                "{\"kind\":\"JSP\",\"sourceFile\":\"stale.jsp\"}\n",
                StandardCharsets.UTF_8);

        Neo4jBatchSummary summary =
                new Neo4jBatchBuilder().build(input, output);
        String nodes = Files.readString(output.resolve("neo4j-nodes.jsonl"));

        assertEquals(1, summary.inputFacts());
        assertTrue(nodes.contains("screen.jsp"));
        assertTrue(!nodes.contains("stale.jsp"));
    }

    @Test
    void mapsServletsAndTheirFlows() throws Exception {
        Path input = tempDir.resolve("servlet-facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("servlet.jsonl"),
                """
                {"kind":"SERVLET","servletName":"OrderServlet","servletClass":"com.example.OrderServlet","urlPatterns":["/orders"],"declarationType":"WEB_XML","sourceFile":"web.xml"}
                {"kind":"E2E_FLOW","flowId":"servlet-flow","presentationType":"SERVLET","servletName":"OrderServlet","strutsAction":"/orders","actionType":"com.example.OrderServlet","physicalObject":"APP.ORDERS"}
                """, StandardCharsets.UTF_8);

        new Neo4jBatchBuilder().build(input, tempDir.resolve("servlet-graph"));
        String nodes = Files.readString(
                tempDir.resolve("servlet-graph/neo4j-nodes.jsonl"));
        String relationships = Files.readString(
                tempDir.resolve("servlet-graph/neo4j-relationships.jsonl"));

        assertTrue(nodes.contains("\"label\":\"Servlet\""));
        assertTrue(nodes.contains("\"servletClass\":\"com.example.OrderServlet\""));
        assertTrue(relationships.contains("\"type\":\"TRIGGERS_FLOW\""));
        assertTrue(relationships.contains("\"type\":\"IMPLEMENTED_BY\""));
    }

    @Test
    void mapsObjectFunctionAsAnE2eLeaf() throws Exception {
        Path input = tempDir.resolve("object-function-facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("object-function.jsonl"),
                """
                {"kind":"OBJECT_FUNCTION_FLOW","flowId":"of-1","repository":"RBS","entryType":"ACTION","entryName":"/blank","entryClass":"com.example.BlankAction","objectFunction":"PPCA.013","objectName":"CUSTOMER","functionCode":"013","resolutionKind":"CONFIG","resolutionKey":"ppca","declaringType":"com.example.BlankValues","declaringMethod":"create","sourceFile":"BlankValues.java","line":12,"callPath":[],"sourceRefs":[],"sha256":"x"}
                """, StandardCharsets.UTF_8);

        new Neo4jBatchBuilder().build(input,
                tempDir.resolve("object-function-graph"));
        String nodes = Files.readString(
                tempDir.resolve("object-function-graph/neo4j-nodes.jsonl"));
        String relationships = Files.readString(
                tempDir.resolve("object-function-graph/neo4j-relationships.jsonl"));

        assertTrue(nodes.contains("\"label\":\"ObjectFunction\""));
        assertTrue(relationships.contains("\"type\":\"RESOLVES_FUNCTION\""));
        assertTrue(relationships.contains(
                "\"end\":\"object-function:PPCA.013\""));
    }
}

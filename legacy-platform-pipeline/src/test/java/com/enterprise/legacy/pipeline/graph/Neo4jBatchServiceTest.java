package com.enterprise.legacy.pipeline.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Neo4jBatchServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void buildsDeduplicatedNodeRelationshipAndCypherBatches() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("discovery.jsonl"),
                """
                {"kind":"JSP","sourceFile":"WebContent/orders.jsp","actions":["/orders.do"]}
                {"kind":"STRUTS_ACTION","sourceFile":"struts.xml","path":"/orders","type":"com.example.OrderAction"}
                {"kind":"EJB_BEAN","sourceFile":"ejb-jar.xml","ejbName":"OrderBean","implementation":"com.example.OrderService"}
                {"kind":"SPRING_BEAN","sourceFile":"context.xml","id":"orderService","className":"com.example.OrderService"}
                {"kind":"DB2_QUERY","sourceFile":"OrderDao.java","declaringType":"com.example.OrderService","declaringMethod":"save","jdbcType":"PreparedStatement","operation":"UPDATE","tables":["APP.ORDERS"],"storedProcedures":[]}
                {"kind":"E2E_FLOW","flowId":"flow-1","screen":"WebContent/orders.jsp","strutsAction":"/orders","physicalObject":"APP.ORDERS","operation":"UPDATE","jdbcType":"PreparedStatement","transaction":"PROPAGATING"}
                {"kind":"CALL_EDGE","sourceFile":"A.java","caller":"com.example.A.run","callee":"com.example.B.save","resolution":"RESOLVED"}
                """, StandardCharsets.UTF_8);

        KnowledgeGraphSummary summary =
                new Neo4jBatchService().build(input, tempDir.resolve("output"));

        assertTrue(summary.nodes() >= 10);
        assertTrue(summary.relationships() >= 8);
        assertEquals(6, summary.constraints());
        assertEquals(5, summary.indexes());

        String nodes = Files.readString(
                tempDir.resolve("output/facts.neo4j-nodes.jsonl"),
                StandardCharsets.UTF_8);
        String relationships = Files.readString(
                tempDir.resolve("output/facts.neo4j-relationships.jsonl"),
                StandardCharsets.UTF_8);
        String cypher = Files.readString(
                tempDir.resolve("output/facts.neo4j-batch.cypher"),
                StandardCharsets.UTF_8);
        assertTrue(nodes.contains("\"label\":\"Screen\""));
        assertTrue(nodes.contains("\"label\":\"Method\""));
        assertTrue(relationships.contains("\"type\":\"READS_OR_WRITES\""));
        assertTrue(relationships.contains("\"type\":\"CALLS\""));
        assertTrue(cypher.contains("CREATE CONSTRAINT"));
        assertTrue(cypher.contains("MERGE"));
    }

    @Test
    void rerunWithUnchangedInputIsCheckpointed() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("one.jsonl"),
                "{\"kind\":\"JSP\",\"sourceFile\":\"one.jsp\",\"actions\":[]}\n",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        Neo4jBatchService service = new Neo4jBatchService();

        KnowledgeGraphSummary first = service.build(input, output);
        KnowledgeGraphSummary second = service.build(input, output);

        assertTrue(first.nodes() >= 2);
        assertEquals(1, second.unchangedRuns());
        assertEquals(first.nodes(), second.nodes());
        assertEquals(first.relationships(), second.relationships());
    }
}

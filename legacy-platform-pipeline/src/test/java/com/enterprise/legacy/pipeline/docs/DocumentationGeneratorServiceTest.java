package com.enterprise.legacy.pipeline.docs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentationGeneratorServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void generatesNavigableDocumentationAndDiagrams() throws Exception {
        Path input = tempDir.resolve("pipeline");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                """
                {"kind":"DDD_FACT","dddKind":"BOUNDED_CONTEXT","name":"Order Management","evidenceRefs":["OrderService.java"],"legacyLinks":["OrderBean"]}
                {"kind":"E2E_FLOW","flowId":"f1","screen":"orders.jsp","strutsAction":"/orders","physicalObject":"APP.ORDERS","sourceRefs":["orders.jsp","OrderService.java","APP.ORDERS"]}
                {"kind":"DB2_QUERY","declaringType":"com.example.OrderService","declaringMethod":"save","operation":"UPDATE","tables":["APP.ORDERS"],"sourceFile":"OrderDao.java"}
                {"kind":"BUSINESS_RULE","name":"Credit limit required","evidence":["OrderService.java"]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("one.openapi.yaml"),
                "openapi: 3.1.0\ninfo:\n  title: Test\n",
                StandardCharsets.UTF_8);
        Files.writeString(input.resolve("one.asyncapi.yaml"),
                "asyncapi: 3.0.0\ninfo:\n  title: Test\n",
                StandardCharsets.UTF_8);

        Path output = tempDir.resolve("docs");
        DocumentationSummary summary =
                new DocumentationGeneratorService().generate(input, output);

        assertTrue(summary.markdownFiles() >= 6);
        assertEquals(1, summary.htmlFiles());
        assertTrue(summary.mermaidFiles() >= 2);
        assertTrue(summary.plantUmlFiles() >= 2);
        assertEquals(1, summary.drawIoFiles());
        assertTrue(summary.openApiFiles() >= 2);
        assertEquals(0, summary.brokenLinks());

        assertTrue(Files.exists(output.resolve("README.md")));
        assertTrue(Files.exists(output.resolve("executive-dashboard.md")));
        assertTrue(Files.exists(output.resolve("source-explorer.md")));
        assertTrue(Files.exists(output.resolve("business-rules.md")));
        assertTrue(Files.exists(output.resolve("db2-lineage.md")));
        assertTrue(Files.exists(output.resolve("e2e-flows.md")));
        assertTrue(Files.exists(output.resolve("index.html")));
        assertTrue(Files.exists(output.resolve("architecture.adoc")));
        assertTrue(Files.exists(output.resolve("diagrams/overview.mmd")));
        assertTrue(Files.exists(output.resolve("diagrams/overview.puml")));
        assertTrue(Files.exists(output.resolve("diagrams/overview.drawio.xml")));
        assertTrue(Files.exists(output.resolve("one.openapi.yaml")));
        assertTrue(Files.exists(output.resolve("one.asyncapi.yaml")));

        String readme = Files.readString(output.resolve("README.md"), StandardCharsets.UTF_8);
        String flows = Files.readString(output.resolve("e2e-flows.md"), StandardCharsets.UTF_8);
        assertTrue(readme.contains("Executive Dashboard"));
        assertTrue(flows.contains("- Source: orders.jsp"));
        assertTrue(flows.contains("APP.ORDERS"));
    }

    @Test
    void rerunIsCheckpointedAndNoArtifactsAreDuplicated() throws Exception {
        Path input = tempDir.resolve("pipeline");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                "{\"kind\":\"DB2_QUERY\",\"declaringType\":\"Dao\",\"declaringMethod\":\"save\",\"operation\":\"UPDATE\",\"tables\":[\"APP.ONE\"],\"sourceFile\":\"Dao.java\"}\n",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("docs");
        DocumentationGeneratorService service = new DocumentationGeneratorService();

        DocumentationSummary first = service.generate(input, output);
        DocumentationSummary second = service.generate(input, output);

        assertEquals(1, first.htmlFiles());
        assertEquals(1, second.unchangedRuns());
        assertEquals(first.markdownFiles(), second.markdownFiles());
    }
}

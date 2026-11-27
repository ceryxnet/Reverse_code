package com.enterprise.discovery.parser.java.docs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class DocumentationGeneratorTest {
    @TempDir
    Path tempDir;

    @Test
    void generatesNavigableDocsDiagramsAndContracts() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                """
                {"kind":"DDD_FACT","dddKind":"BOUNDED_CONTEXT","name":"Order Management","evidenceRefs":["OrderService.java"]}
                {"kind":"E2E_FLOW","strutsAction":"/orders","physicalObject":"APP.ORDERS","sourceRefs":["orders.jsp","OrderService.java","APP.ORDERS"]}
                {"kind":"DB2_QUERY","operation":"UPDATE","sourceFile":"OrderDao.java","tables":["APP.ORDERS"]}
                """, StandardCharsets.UTF_8);
        Files.writeString(input.resolve("openapi.yaml"),
                "openapi: 3.1.0\n", StandardCharsets.UTF_8);
        Files.writeString(input.resolve("asyncapi.yaml"),
                "asyncapi: 3.0.0\n", StandardCharsets.UTF_8);

        DocumentationSummary summary =
                new DocumentationGenerator().generate(input,
                        tempDir.resolve("documentation"));

        assertEquals(3, summary.inputFacts());
        assertTrue(summary.markdownFiles() >= 6);
        assertEquals(1, summary.asciiDocFiles());
        assertEquals(1, summary.htmlFiles());
        assertTrue(summary.mermaidFiles() >= 1);
        assertTrue(summary.plantUmlFiles() >= 1);
        assertEquals(1, summary.drawIoFiles());
        assertEquals(2, summary.openApiFiles());
        assertEquals(0, summary.missingCitations());
        assertTrue(Files.exists(tempDir.resolve("documentation/README.md")));
        assertTrue(Files.exists(tempDir.resolve("documentation/architecture.adoc")));
        assertTrue(Files.exists(tempDir.resolve("documentation/index.html")));
        assertTrue(Files.exists(tempDir.resolve("documentation/diagrams/overview.mmd")));
        assertTrue(Files.exists(tempDir.resolve("documentation/diagrams/overview.puml")));
        assertTrue(Files.exists(tempDir.resolve("documentation/diagrams/overview.drawio.xml")));
        assertTrue(Files.exists(tempDir.resolve("documentation/openapi.yaml")));
        assertTrue(Files.exists(tempDir.resolve("documentation/asyncapi.yaml")));
    }
}

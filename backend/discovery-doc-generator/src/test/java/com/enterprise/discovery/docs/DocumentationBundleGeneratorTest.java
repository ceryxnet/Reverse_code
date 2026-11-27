package com.enterprise.discovery.docs;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

class DocumentationBundleGeneratorTest {
    @TempDir
    Path tempDir;

    @Test
    void createsStructuredDocumentationBundle() throws Exception {
        Path input = tempDir.resolve("facts");
        Files.createDirectories(input);
        Files.writeString(input.resolve("facts.jsonl"),
                "{\"kind\":\"DDD_FACT\",\"dddKind\":\"BOUNDED_CONTEXT\",\"name\":\"Orders\"}\n");

        var summary = new DocumentationBundleGenerator()
                .generate(input, tempDir.resolve("output"));

        assertTrue(summary.markdownFiles() >= 6);
        assertTrue(Files.exists(tempDir.resolve("output/documentation/index.html")));
        assertTrue(Files.exists(tempDir.resolve("output/documentation/diagrams/overview.mmd")));
    }
}

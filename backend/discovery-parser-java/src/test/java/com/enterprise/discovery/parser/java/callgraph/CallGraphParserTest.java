package com.enterprise.discovery.parser.java.callgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class CallGraphParserTest {
    @TempDir
    Path tempDir;

    @Test
    void buildsSourceCallGraphAndDetectsCycle() throws Exception {
        Path root = tempDir.resolve("source");
        Files.createDirectories(root);
        Files.writeString(root.resolve("A.java"),
                """
                package com.example;
                public class A {
                    public void a() { b(); }
                    public void b() { a(); }
                    public void unused() {}
                }
                """, StandardCharsets.UTF_8);

        CallGraphSummary summary =
                new CallGraphParser().parseBatch(List.of(root.resolve("A.java")),
                        root, tempDir.resolve("callgraph-output.jsonl"));

        assertEquals(1, summary.javaFiles());
        assertEquals(3, summary.methods());
        assertTrue(summary.resolvedEdges() >= 2);
        assertTrue(summary.cyclicComponents() >= 1);
        assertTrue(summary.deadCodeCandidates() >= 1);
        String jsonl = Files.readString(tempDir.resolve("callgraph-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"CALL_EDGE\""));
        assertTrue(jsonl.contains("\"resolution\":\"RESOLVED\""));
    }
}

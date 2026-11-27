package com.enterprise.discovery.parser.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.discovery.parser.java.model.JavaAstArtifact;
import com.enterprise.discovery.parser.java.model.JavaMethodArtifact;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class Java6AstParserTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesJava6InnerClassGenericsFieldsMethodsAndReflection() throws Exception {
        Path root = tempDir.resolve("source");
        Files.createDirectories(root);
        Path source = root.resolve("LegacyOrder.java");
        Files.writeString(source,
                """
                package com.example;
                import java.util.ArrayList;
                import java.util.List;

                @Deprecated
                public class LegacyOrder {
                    private String status;
                    private List<String> lines = new ArrayList<String>();

                    public String getStatus() { return status; }
                    public void setStatus(String status) { this.status = status; }

                    public int calculate(int value) {
                        if (value > 10) {
                            for (int index = 0; index < value; index++) {
                                if (index % 2 == 0) return 1;
                            }
                        }
                        return 0;
                    }

                    public Object load(String className) throws Exception {
                        Class<?> type = Class.forName(className);
                        return type.getConstructor().newInstance();
                    }

                    class LineItem {
                        private long quantity;
                    }
                }
                """, StandardCharsets.UTF_8);

        JavaAstArtifact artifact =
                new Java6AstParser(new ObjectMapper()).parseOne(root, source);

        assertTrue(artifact.parsed());
        assertEquals("com.example", artifact.packageName());
        assertEquals(3, artifact.fields().size());
        assertTrue(artifact.types().stream().anyMatch(type ->
                type.name().endsWith(".LineItem") && type.innerClass()));
        assertTrue(artifact.types().stream().anyMatch(type ->
                "com.example.LegacyOrder".equals(type.name())));

        JavaMethodArtifact getter = artifact.methods().stream()
                .filter(method -> method.name().equals("getStatus")).findFirst().orElseThrow();
        JavaMethodArtifact setter = artifact.methods().stream()
                .filter(method -> method.name().equals("setStatus")).findFirst().orElseThrow();
        JavaMethodArtifact calculate = artifact.methods().stream()
                .filter(method -> method.name().equals("calculate")).findFirst().orElseThrow();
        JavaMethodArtifact load = artifact.methods().stream()
                .filter(method -> method.name().equals("load")).findFirst().orElseThrow();

        assertFalse(getter.requiresSemanticAnalysis());
        assertEquals("GETTER", getter.triageReason());
        assertFalse(setter.requiresSemanticAnalysis());
        assertEquals("SETTER", setter.triageReason());
        assertTrue(calculate.requiresSemanticAnalysis());
        assertTrue(calculate.cyclomaticComplexity() > 2);
        assertTrue(load.requiresSemanticAnalysis());
        assertTrue(load.exceptions().contains("Exception"));

        assertEquals(2, artifact.reflectionCalls().size());
        assertTrue(artifact.reflectionCalls().stream()
                .anyMatch(call -> "CLASS_FOR_NAME".equals(call.kind())));
        assertTrue(artifact.reflectionCalls().stream()
                .anyMatch(call -> "CONSTRUCTOR_NEW_INSTANCE".equals(call.kind())));
    }

    @Test
    void batchProcessingWritesJsonlAndLimitsBatchSize() throws Exception {
        Path root = tempDir.resolve("source");
        Files.createDirectories(root);
        List<Path> sources = new java.util.ArrayList<>();
        for (int index = 0; index < 501; index++) {
            Path source = root.resolve("Type" + index + ".java");
            Files.writeString(source,
                    "public class Type" + index + " { public void run() {} }",
                    StandardCharsets.UTF_8);
            sources.add(source);
        }
        Path output = tempDir.resolve("ast_output.jsonl");
        JavaParsingSummary summary = new Java6AstParser(new ObjectMapper())
                .parseBatch(sources, root, output);
        assertEquals(501, summary.parsedFiles());
        assertEquals(501, summary.methodCount());
        assertEquals(501, Files.readAllLines(output, StandardCharsets.UTF_8).size());
    }
}

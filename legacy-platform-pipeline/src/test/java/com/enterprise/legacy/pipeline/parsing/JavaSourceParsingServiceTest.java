package com.enterprise.legacy.pipeline.parsing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JavaSourceParsingServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesJava6StyleSourceAndExtractsFacts() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("LegacyService.java"),
                """
                package com.example;

                import java.util.List;

                @Deprecated
                public class LegacyService {
                    public enum Status { ACTIVE, CLOSED }

                    @Transactional
                    public String calculate(List<String> values, boolean enabled) {
                        if (enabled) {
                            for (String value : values) {
                                if (value.length() > 2) {
                                    return value;
                                }
                            }
                        }
                        try {
                            Class<?> type = Class.forName("com.example.Legacy");
                            java.lang.reflect.Method method =
                                type.getMethod("run");
                            method.invoke(type.newInstance());
                        } catch (Exception exception) {
                            return "error";
                        }
                        return "none";
                    }
                }
                """, StandardCharsets.UTF_8);

        JavaSourceParsingService service = new JavaSourceParsingService();
        JavaParsingSummary summary =
                service.parse(source, tempDir.resolve("output"));

        assertEquals(1, summary.parsedFiles());
        assertEquals(0, summary.failedFiles());
        assertTrue(summary.typeFacts() >= 2);
        assertTrue(summary.methodFacts() >= 1);
        assertTrue(summary.reflectionFacts() >= 4);

        Path jsonl = tempDir.resolve("output/source.java-facts.jsonl");
        String content = Files.readString(jsonl, StandardCharsets.UTF_8);
        assertTrue(content.contains("\"packageName\":\"com.example\""));
        assertTrue(content.contains("\"kind\":\"CLASS\""));
        assertTrue(content.contains("\"kind\":\"ENUM\""));
        assertTrue(content.contains("\"name\":\"calculate\""));
        assertTrue(content.contains("\"kind\":\"CLASS_FOR_NAME\""));
        assertTrue(content.contains("\"kind\":\"METHOD_INVOKE\""));
    }

    @Test
    void unchangedSourceIsSkippedByCheckpoint() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("A.java"),
                "public class A { public void run() {} }\n",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");

        JavaSourceParsingService service = new JavaSourceParsingService();
        JavaParsingSummary first = service.parse(source, output);
        JavaParsingSummary second = service.parse(source, output);

        assertEquals(1, first.parsedFiles());
        assertEquals(0, second.parsedFiles());
        assertEquals(1, second.unchangedFiles());
    }

    @Test
    void changedSourceProducesAReplacementFactAndParseFailureIsRecorded() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Path javaFile = source.resolve("A.java");
        Files.writeString(javaFile,
                "public class A { public void run() {} }\n",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");

        JavaSourceParsingService service = new JavaSourceParsingService();
        service.parse(source, output);
        Files.writeString(javaFile,
                "public class A { this is not valid Java }",
                StandardCharsets.UTF_8);
        JavaParsingSummary changed = service.parse(source, output);

        assertEquals(0, changed.parsedFiles());
        assertEquals(1, changed.failedFiles());
        String jsonl = Files.readString(
                output.resolve("source.java-facts.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"parsed\":false"));
        assertTrue(jsonl.contains("parseProblems"));
    }

    @Test
    void recordsMethodComplexityAndAnnotations() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Path javaFile = source.resolve("Complex.java");
        Files.writeString(javaFile,
                """
                public class Complex {
                    @SuppressWarnings("unchecked")
                    public int choose(int value) {
                        if (value > 10) return 2;
                        while (value > 0) value--;
                        return value == 0 ? 1 : 0;
                    }
                }
                """, StandardCharsets.UTF_8);
        JavaParseResult result = new JavaSourceParsingService()
                .parseOne(source, javaFile, "test-sha");

        assertTrue(result.parsed());
        assertEquals(1, result.methods().size());
        JavaMethodFact method = result.methods().getFirst();
        assertEquals("choose", method.name());
        assertTrue(method.cyclomaticComplexity() >= 4);
        assertTrue(method.annotations().contains("SuppressWarnings"));
    }
}

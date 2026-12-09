package com.enterprise.discovery.api.rag;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PipelineFactsControllerTest {
    @TempDir
    Path directory;

    @Test
    void statisticsCountAllTypedFactsAndRefreshChangedAndDeletedFiles() throws Exception {
        Path first = directory.resolve("first.jsonl");
        Path second = directory.resolve("second.jsonl");
        Files.writeString(first, """
                {"kind":"JAVA"}
                {"objectKind": "DB2"}
                {"dddKind":"DOMAIN"}
                {"untyped":true}
                """);
        Files.writeString(second, "{\"kind\":\"JAVA\"}\n");
        PipelineFactsController controller = new PipelineFactsController(directory.toString());

        assertStats(controller.stats(), 2, Map.of("JAVA", 2L, "DB2", 1L, "DOMAIN", 1L));
        assertStats(controller.stats(), 2, Map.of("JAVA", 2L, "DB2", 1L, "DOMAIN", 1L));

        Files.writeString(first, "{\"kind\":\"WEB\"}\n");
        Files.delete(second);
        assertStats(controller.stats(), 1, Map.of("WEB", 1L));
    }

    @Test
    void statisticsCanBeLimitedToOneRepository() throws Exception {
        Path alpha = Files.createDirectories(directory.resolve("alpha_DISCOVER"));
        Path beta = Files.createDirectories(directory.resolve("beta_DISCOVER"));
        Files.writeString(alpha.resolve("facts.jsonl"), "{\"kind\":\"JAVA\"}\n");
        Files.writeString(beta.resolve("facts.jsonl"), "{\"kind\":\"DB2\"}\n");
        PipelineFactsController controller =
                new PipelineFactsController(directory.toString());

        assertStats(controller.stats("alpha"), 1, Map.of("JAVA", 1L));
        assertStats(controller.stats("beta"), 1, Map.of("DB2", 1L));
    }

    private static void assertStats(Map<String, Object> stats, int files, Map<String, Long> counts) {
        assertEquals(files, stats.get("jsonlFiles"));
        assertEquals(counts, stats.get("facts"));
    }
}

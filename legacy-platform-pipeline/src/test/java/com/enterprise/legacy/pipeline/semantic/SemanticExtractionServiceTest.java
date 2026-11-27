package com.enterprise.legacy.pipeline.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

class SemanticExtractionServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void triageExcludesGettersAndCachesSuccessfulInference() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("OrderService.java"),
                """
                public class OrderService {
                    public void calculate() {
                        if (true) {
                            if (true) {}
                        }
                    }
                    public String getStatus() { return "OPEN"; }
                }
                """, StandardCharsets.UTF_8);

        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/generate", exchange -> {
            calls.incrementAndGet();
            byte[] body = "{\"response\":\"{\\\"rules\\\":[]} \"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            SemanticExtractionConfig config = new SemanticExtractionConfig(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "test-model", Duration.ofSeconds(5), 3, 12000, 3,
                    Duration.ofSeconds(1));
            SemanticExtractionService service = new SemanticExtractionService(config);
            SemanticExtractionSummary first =
                    service.extract(source, tempDir.resolve("output"));
            SemanticExtractionSummary second =
                    service.extract(source, tempDir.resolve("output"));

            assertEquals(1, first.candidates());
            assertEquals(1, first.excludedBoilerplate());
            assertEquals(1, first.inferenceCalls());
            assertEquals(1, second.cacheHits());
            assertEquals(1, calls.get());

            String findings = Files.readString(
                    tempDir.resolve("output/semantic-findings.jsonl"),
                    StandardCharsets.UTF_8);
            String cache = Files.readString(
                    tempDir.resolve("output/semantic-response-cache.jsonl"),
                    StandardCharsets.UTF_8);
            assertTrue(findings.contains("\"status\":\"SUCCEEDED\""));
            assertTrue(cache.contains("\"promptKey\":\""));
            assertTrue(cache.contains("\"model\":\""));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retriesFailuresAndCacheStoresSuccessfulResponse() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("ComplexService.java"),
                """
                public class ComplexService {
                    public int calculate(int value) {
                        if (value > 0) {
                            if (value > 10) return 2;
                        }
                        return 1;
                    }
                }
                """, StandardCharsets.UTF_8);

        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/generate", exchange -> {
            int call = calls.incrementAndGet();
            if (call == 1) {
                exchange.sendResponseHeaders(500, -1);
            } else {
                byte[] body = "{\"response\":\"success\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        try {
            SemanticExtractionConfig config = new SemanticExtractionConfig(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "test-model", Duration.ofSeconds(5), 2, 12000, 3,
                    Duration.ofSeconds(1));
            SemanticExtractionSummary summary =
                    new SemanticExtractionService(config).extract(
                            source, tempDir.resolve("output"));

            assertEquals(1, summary.candidates());
            assertEquals(1, summary.inferenceCalls());
            assertEquals(0, summary.failures());
            assertEquals(2, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void opensCircuitAfterRepeatedFailures() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("DbService.java"),
                """
                public class DbService {
                    public void load() {
                        if (true) {
                            java.sql.Statement statement = null;
                            statement.executeQuery("SELECT * FROM APP.ORDER");
                        }
                    }
                }
                """, StandardCharsets.UTF_8);

        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/generate", exchange -> {
            calls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try {
            SemanticExtractionConfig config = new SemanticExtractionConfig(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "test-model", Duration.ofSeconds(5), 1, 12000, 1,
                    Duration.ofMinutes(1));
            SemanticExtractionSummary summary =
                    new SemanticExtractionService(config).extract(
                            source, tempDir.resolve("output"));

            assertEquals(1, summary.failures());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }
}

package com.enterprise.discovery.parser.java.semantic;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import com.fasterxml.jackson.databind.ObjectMapper;

class SemanticTriageAndCacheTest {
    @TempDir
    Path tempDir;

    @Test
    void rejectsMalformedAiNodeUrl() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> SemanticExtractionConfig.defaults("not-a-url"));
        assertTrue(exception.getMessage().contains("http://"));
    }

    @Test
    void rejectsUnavailableAiNodeBeforeWritingSuccessfulSummary() throws Exception {
        Path root = tempDir.resolve("source");
        Files.createDirectories(root);
        Files.writeString(root.resolve("Business.java"),
                """
                class Business {
                    int validate(int value) {
                        if (value < 0) return 0;
                        if (value > 100) return 100;
                        return value;
                    }
                }
                """, StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> {
            byte[] body = "{\"models\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            SemanticExtractionConfig config = new SemanticExtractionConfig(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    "test-model", Duration.ofSeconds(2), 1, 12000,
                    3, Duration.ofSeconds(1));

            Exception exception = assertThrows(Exception.class,
                    () -> new SemanticTriageAndCache(config)
                            .extract(root, tempDir.resolve("output")));
            assertTrue(exception.getMessage().contains("not available"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void acceptsOpenAiCompatibleModelsAndChatEndpoint() throws Exception {
        Path root = tempDir.resolve("openai-source");
        Files.createDirectories(root);
        Files.writeString(root.resolve("Business.java"),
                """
                class Business {
                    int validate(int value) {
                        if (value < 0) return 0;
                        if (value > 100) return 100;
                        return value;
                    }
                }
                """, StandardCharsets.UTF_8);
        java.util.concurrent.atomic.AtomicReference<String> modelsAuthorization =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> chatAuthorization =
                new java.util.concurrent.atomic.AtomicReference<>();
        HttpServer server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/models", exchange -> {
            modelsAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"data\":[{\"id\":\"local-model\"}]}");
        });
        server.createContext("/v1/chat/completions", exchange -> {
            chatAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String request = new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(request.contains("\"stream\":false"));
            assertTrue(request.contains("\"model\":\"local-model\""));
            respond(exchange, 200,
                    "{\"choices\":[{\"message\":{\"content\":\"{\\\"outcome\\\":\\\"valid\\\"}\"}}]}");
        });
        server.start();
        try {
            SemanticExtractionConfig config = new SemanticExtractionConfig(
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                    AiNodeProvider.OPENAI, "local-model",
                    Duration.ofSeconds(2), 1, 12000, 3, Duration.ofSeconds(1),
                    "test-api-key");

            java.util.concurrent.atomic.AtomicLong total =
                    new java.util.concurrent.atomic.AtomicLong();
            java.util.concurrent.atomic.AtomicLong progress =
                    new java.util.concurrent.atomic.AtomicLong();
            SemanticExtractionSummary summary = new SemanticTriageAndCache(config)
                    .extract(root, tempDir.resolve("openai-output"),
                            SemanticExtractionScope.all(),
                            new java.util.concurrent.atomic.AtomicBoolean(),
                            total::set, progress::set);

            assertEquals(1, summary.inferenceCalls());
            assertEquals(0, summary.failures());
            assertEquals(1, total.get());
            assertEquals("Bearer test-api-key", modelsAuthorization.get());
            assertEquals("Bearer test-api-key", chatAuthorization.get());
            assertEquals(1, progress.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void normalizesOpenAiCompatibleModelLists() throws Exception {
        var json = new ObjectMapper().readTree(
                "{\"data\":[{\"id\":\"zeta\"},{\"id\":\"alpha\"},{\"id\":\"alpha\"}]}");

        assertEquals(List.of("alpha", "zeta"),
                AiNodeProvider.LMSTUDIO.extractModelNames(json));
        assertEquals("http://localhost:1234/v1/models",
                AiNodeProvider.LMSTUDIO.modelsEndpoint("http://localhost:1234///"));
    }

    @Test
    void scopesCandidatesToExactDomainModuleAndMethod() throws Exception {
        Path root = tempDir.resolve("scoped-source");
        Files.createDirectories(root.resolve("ACC/Module/src"));
        Files.createDirectories(root.resolve("CASH/Module/src"));
        Files.writeString(root.resolve("ACC/Module/src/Payment.java"),
                """
                package com.example.acc;
                class Payment {
                    int validate(int value) {
                        if (value < 0) return 0;
                        if (value > 100) return 100;
                        return value;
                    }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("CASH/Module/src/Cash.java"),
                """
                package com.example.cash;
                class Cash {
                    int calculate(int value) {
                        if (value == 0) return 1;
                        if (value < 0) return -value;
                        return value * 2;
                    }
                }
                """, StandardCharsets.UTF_8);

        SemanticTriageAndCache service = new SemanticTriageAndCache(
                SemanticExtractionConfig.defaults("http://127.0.0.1"));
        var selected = service.candidates(root, new SemanticExtractionScope(
                "ACC", "ACC/Module/src", "", "", "", "validate", 0, 0, 50));

        assertTrue(selected.size() == 1);
        assertTrue(selected.getFirst().domain().equals("ACC"));
        assertTrue(selected.getFirst().methodName().equals("validate"));
        assertTrue(service.domains(root).size() == 2);
    }

    @Test
    void domainCatalogIncludesJavaClassesWithoutSemanticCandidates() throws Exception {
        Path root = tempDir.resolve("all-java-source");
        Path module = Files.createDirectories(root.resolve("ACC/ejb/src"));
        Files.writeString(module.resolve("EjbFacade.java"),
                """
                package com.example.ejb;
                class EjbFacade {
                    String identity() {
                        return "facade";
                    }
                }
                """, StandardCharsets.UTF_8);

        var service = new SemanticTriageAndCache(
                SemanticExtractionConfig.defaults("http://127.0.0.1"));
        var domains = service.domains(root);

        assertEquals(1, domains.size());
        assertEquals(1, domains.getFirst().candidates());
        assertTrue(domains.getFirst().javaSources().isEmpty());
        var javaSources = service.javaSources(
                root, "ACC", "ACC/ejb/src");
        assertEquals(1, javaSources.size());
        assertEquals("ACC/ejb/src/EjbFacade.java",
                javaSources.getFirst().sourceFile());
        assertEquals(List.of("com.example.ejb.EjbFacade"),
                javaSources.getFirst().classes());

        var initialTriageCandidates = service.candidates(
                root, new SemanticExtractionScope(
                        "ACC", "ACC/ejb/src", "", "", "", "", 0, 0, 50));
        assertEquals(1, initialTriageCandidates.size());
        assertEquals("identity", initialTriageCandidates.getFirst().methodName());
        assertEquals("EJB_BUSINESS",
                initialTriageCandidates.getFirst().triageReason());

        var candidates = service.candidates(root, new SemanticExtractionScope(
                        "ACC", "ACC/ejb/src", "", "",
                        "ACC/ejb/src/EjbFacade.java", "", 0, 0, 50));

        assertEquals(1, candidates.size());
        assertEquals("identity", candidates.getFirst().methodName());
        assertEquals("EJB_BUSINESS", candidates.getFirst().triageReason());
    }

    @Test
    void explicitModuleAndPackageIncludeAllConcreteMethods() throws Exception {
        Path root = tempDir.resolve("manual-scope-source");
        Path packageDirectory = Files.createDirectories(
                root.resolve("BNFC/RbsER/RbsERBusiness/src/it/elsag/rbs/er/business"));
        Files.writeString(packageDirectory.resolve("ERFunctions.java"),
                """
                package it.elsag.rbs.er.business;
                class ERFunctions {
                    int calculate(int value) {
                        return value;
                    }
                    int calculateWithLog(int value) {
                        LOGGER.info("calculate");
                        return value;
                    }
                    void trace() {
                        if (LOGGER.isTraceEnabled()) {
                            LOGGER.trace("trace");
                        }
                    }
                    private static final Logger LOGGER = null;
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(packageDirectory.resolve("ERTawFunctions.java"),
                """
                package it.elsag.rbs.er.business;
                class ERTawFunctions {
                    String identify() {
                        return "taw";
                    }
                }
                """, StandardCharsets.UTF_8);

        var service = new SemanticTriageAndCache(
                SemanticExtractionConfig.defaults("http://127.0.0.1"));
        var candidates = service.candidates(root, new SemanticExtractionScope(
                "BNFC", "BNFC/RbsER/RbsERBusiness",
                "it.elsag.rbs.er.business", "", "", "", 0, 0, 500));

        assertEquals(3, candidates.size());
        assertTrue(candidates.stream()
                .anyMatch(candidate -> candidate.declaringType()
                        .endsWith("ERFunctions")));
        assertTrue(candidates.stream()
                .anyMatch(candidate -> candidate.declaringType()
                        .endsWith("ERTawFunctions")));
        assertTrue(candidates.stream().anyMatch(candidate ->
                candidate.methodName().equals("calculateWithLog")));
    }

    @Test
    void serializesUnstructuredModelResponseAsValidJson() throws Exception {
        var method = SemanticTriageAndCache.class.getDeclaredMethod(
                "toFindingJson", SemanticFindingArtifact.class);
        method.setAccessible(true);
        SemanticFindingArtifact finding = new SemanticFindingArtifact(
                "key", "model", "A.java", "A", "run", 10,
                "COMPLEXITY", "SUCCEEDED",
                "The model said \"quoted value\"\\nwith \\\\ slash",
                "2026-12-01T00:00:00Z");

        String json = (String) method.invoke(null, finding);
        var parsed = new ObjectMapper().readTree(json);

        assertTrue(parsed.path("response").asText()
                .contains("\"quoted value\""));
        assertTrue(parsed.path("response").asText().contains("\\ slash"));
    }

    @Test
    void promptRequiresReadableEvidenceChapters() throws Exception {
        var method = SemanticTriageAndCache.class.getDeclaredMethod(
                "buildPrompt", SemanticCandidateArtifact.class);
        method.setAccessible(true);
        var candidate = new SemanticCandidateArtifact(
                "Business.java", "Business", "calculate", "int calculate(int value)",
                10, 2, List.of(), "return value;", "COMPLEXITY");

        String prompt = (String) method.invoke(
                new SemanticTriageAndCache(
                        SemanticExtractionConfig.defaults("http://127.0.0.1")),
                candidate);

        assertTrue(prompt.contains("## Business Rules"));
        assertTrue(prompt.contains("## Source Evidence"));
        assertTrue(prompt.contains("not JSON"));
        assertFalse(prompt.contains("## Scopo"));
        assertFalse(prompt.contains("Nessuna evidenza"));
    }

    private static void respond(
            com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}

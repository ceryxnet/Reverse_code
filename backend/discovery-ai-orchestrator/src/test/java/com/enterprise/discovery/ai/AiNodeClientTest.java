package com.enterprise.discovery.ai;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiNodeClientTest {
    private WireMockServer wireMock;

    @BeforeEach
    void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
        configureFor("localhost", wireMock.port());
    }

    @AfterEach
    void stopWireMock() {
        wireMock.stop();
    }

    @Test
    void cachesSecondCallAndReturnsSameResponse() throws Exception {
        stubFor(post("/v1/chat/completions")
                .willReturn(okJson("""
                        {"choices":[{"message":{"content":"{\\"businessRules\\":[\\"credit limit is required\\"],\\"validations\\":[],\\"formula\\":\\"limit\\",\\"outcome\\":\\"approved\\"}"}}]}
                        """)));
        JdbcTemplate jdbc = h2Template();

        AiNodeClient client = new AiNodeClient(
                "http://localhost:" + wireMock.port(), "test-model", Duration.ofSeconds(5),
                jdbc, 3, 50);
        String first = client.complete("Extract rules", "Method calculates a credit limit");
        String second = client.complete("Extract rules", "Method calculates a credit limit");

        assertEquals(first, second);
        assertTrue(first.contains("credit limit"));
        verify(1, postRequestedFor(urlEqualTo("/v1/chat/completions")));
        verify(postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(containing("exclusively in English")));
    }

    @Test
    void retriesTransientFailureAndThenSucceeds() throws Exception {
        stubFor(post("/v1/chat/completions")
                .inScenario("retry")
                .whenScenarioStateIs("Started")
                .willSetStateTo("Success")
                .willReturn(serverError()));
        stubFor(post("/v1/chat/completions")
                .inScenario("retry")
                .whenScenarioStateIs("Success")
                .willReturn(okJson("""
                        {"choices":[{"message":{"content":"{\\"businessRules\\":[\\"rule\\"],\\"validations\\":[],\\"formula\\":\\"x\\",\\"outcome\\":\\"ok\\"}"}}]}
                        """)));
        JdbcTemplate jdbc = h2Template();
        AiNodeClient client = new AiNodeClient(
                "http://localhost:" + wireMock.port(), "retry-model", Duration.ofSeconds(5),
                jdbc, 3, 50);

        String response = client.complete("Extract", "Retry this request");

        assertTrue(response.contains("businessRules"));
        verify(2, postRequestedFor(urlEqualTo("/v1/chat/completions")));
    }

    private static JdbcTemplate h2Template() {
        var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:ai" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE llm_response_cache (
                    prompt_key CHAR(64) NOT NULL,
                    model_name VARCHAR(255) NOT NULL,
                    response_json CLOB NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY(prompt_key, model_name)
                )
                """);
        return jdbc;
    }
}

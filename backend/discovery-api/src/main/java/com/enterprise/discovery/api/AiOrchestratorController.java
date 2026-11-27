package com.enterprise.discovery.api;

import com.enterprise.discovery.ai.AiNodeClient;
import com.enterprise.discovery.ai.TechnologyLeakageValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/phase5/ai")
public class AiOrchestratorController {
    private final JdbcTemplate jdbcTemplate;

    @Value("${AI_NODE_URL:http://127.0.0.1:11434}")
    private String aiNodeUrl;

    @Value("${AI_MODEL:qwen2.5-coder:7b-instruct}")
    private String aiModel;

    @Value("${AI_TIMEOUT_SECONDS:300}")
    private int timeoutSeconds;

    @Value("${AI_RETRY_MAX_ATTEMPTS:5}")
    private int retryAttempts;

    public AiOrchestratorController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostMapping("/complete")
    public Map<String, String> complete(@RequestBody Map<String, String> request)
            throws Exception {
        AiNodeClient client = new AiNodeClient(
                aiNodeUrl, aiModel, Duration.ofSeconds(timeoutSeconds),
                jdbcTemplate, retryAttempts, 50);
        String response = client.complete(
                request.getOrDefault("systemPrompt",
                        "Extract evidence-grounded business concepts as JSON."),
                request.getOrDefault("userPrompt", ""));
        TechnologyLeakageValidator.ValidationResult validation =
                new TechnologyLeakageValidator().validate(response);
        if (!validation.valid()) {
            response = new TechnologyLeakageValidator().sanitize(response);
        }
        return Map.of("response", response,
                "leakageValid",
                Boolean.toString(validation.valid()));
    }

    @GetMapping("/models")
    public Map<String, String> models() {
        return Map.of("fastModel", "qwen2.5-coder:7b-instruct",
                "principalModel", "qwen2.5-coder:14b-instruct",
                "nodeUrl", aiNodeUrl);
    }
}

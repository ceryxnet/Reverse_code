package com.enterprise.discovery.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/system")
public class SystemStatusController {
    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of(
                "service", "legacy-discovery-backend",
                "status", "READY",
                "timestamp", Instant.now().toString(),
                "pipelines", 15
        );
    }
}

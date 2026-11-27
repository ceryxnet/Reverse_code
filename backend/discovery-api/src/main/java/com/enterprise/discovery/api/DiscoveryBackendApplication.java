package com.enterprise.discovery.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.enterprise.discovery")
public class DiscoveryBackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(DiscoveryBackendApplication.class, args);
    }
}

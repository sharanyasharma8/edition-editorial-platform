package com.edition.editorial.health;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
public class ServiceInfoController {

    private final String serviceVersion;

    public ServiceInfoController(
            @Value("${spring.application.version:0.1.0-SNAPSHOT}") String serviceVersion) {
        this.serviceVersion = serviceVersion;
    }

    /**
     * Process liveness only. Database readiness is reported separately by Actuator.
     */
    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of(
                "status", "alive",
                "service", "edition-editorial-api",
                "mode", "public-reader-and-internal-commands");
    }

    @GetMapping("/info")
    public Map<String, String> info() {
        return Map.of(
                "service", "edition-editorial-api",
                "version", serviceVersion,
                "editorialCommands", "internal-bff-only");
    }
}

package com.ota.infrastructure.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liveness endpoint used by the frontend and the Docker healthchecks. Other HTTP
 * methods on the path are rejected by Spring MVC with 405.
 */
@RestController
public class HealthController {

    @GetMapping("/api/health")
    public HealthResponse health() {
        return HealthResponse.UP;
    }
}

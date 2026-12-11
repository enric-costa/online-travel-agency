package com.ota.infrastructure.web;

/**
 * Body of the health endpoint, serialised as {@code {"status":"UP"}}.
 */
public record HealthResponse(String status) {

    public static final HealthResponse UP = new HealthResponse("UP");
}

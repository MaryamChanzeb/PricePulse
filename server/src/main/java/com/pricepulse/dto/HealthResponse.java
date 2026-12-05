package com.pricepulse.dto;

import java.time.Instant;

/** GET /api/health: is the server up, can it reach the database, which version runs. */
public record HealthResponse(String status, String database, String version, Instant checkedAt) {

    public boolean up() {
        return "UP".equals(status);
    }
}

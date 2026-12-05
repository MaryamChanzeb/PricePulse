package com.pricepulse.service;

import com.pricepulse.dto.HealthResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;

/**
 * Health check for hosting (Render pings it) and for people: the server is UP only when the database answers
 * within 2 seconds. No user data and no settings are shown.
 */
@Service
public class HealthService {

    static final int DATABASE_TIMEOUT_SECONDS = 2;

    private final DataSource dataSource;
    private final String version;

    public HealthService(DataSource dataSource, @Value("${pricepulse.version:1.0.0}") String version) {
        this.dataSource = dataSource;
        this.version = version;
    }

    public HealthResponse check() {
        boolean databaseUp;
        try (Connection connection = dataSource.getConnection()) {
            databaseUp = connection.isValid(DATABASE_TIMEOUT_SECONDS);
        } catch (SQLException unreachable) {
            databaseUp = false;
        }
        return new HealthResponse(databaseUp ? "UP" : "DOWN", databaseUp ? "UP" : "DOWN", version, Instant.now());
    }
}

package com.pricepulse.dto;

import java.time.Instant;

/**
 * One row of the admin "Extension users" table. The e-mail is masked (ma***@mail.pk): the admin needs to tell
 * accounts apart, not to read their addresses. status: ACTIVE (last 7 days), IDLE (last 30 days), INACTIVE (older),
 * NO_ACTIVITY (never used the extension). lastActivity: the latest price sent, product watched or usage heartbeat.
 * usageSeconds: active time with the extension, null while usage is not tracked (database/migrate-telemetry.sql).
 * productsViewed: different products the user's extension recorded.
 */
public record ExtensionUserResponse(Long id, String name, String maskedEmail, String role, Instant joinedAt,
                                    Instant lastActivity, long pricesSent, long watching, String status,
                                    Long usageSeconds, long productsViewed) {
}

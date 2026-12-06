package com.pricepulse.dto;

import java.time.Instant;

/**
 * One row of the admin "Extension users" table. The e-mail is masked (ma***@mail.pk): the admin needs to tell
 * accounts apart, not to read their addresses. status: ACTIVE (last 7 days), IDLE (last 30 days), INACTIVE (older),
 * NO_ACTIVITY (never sent a price or watched a product).
 */
public record ExtensionUserResponse(Long id, String name, String maskedEmail, String role, Instant joinedAt,
                                    Instant lastActivity, long pricesSent, long watching, String status) {
}

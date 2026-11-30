package com.pricepulse.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** One row of the admin's flagged list (FR-36, wireframe Screen 5): product, who sent it, the price, the last known price. */
public record FlaggedObservationResponse(
        Long id,
        Long productId,
        String productTitle,
        String storeName,
        String submittedBy,
        BigDecimal price,
        BigDecimal lastKnownPrice,
        Instant observedAt) {
}

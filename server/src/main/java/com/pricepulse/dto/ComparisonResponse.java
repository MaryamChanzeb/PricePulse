package com.pricepulse.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** The same (or a very similar) product at another store, with its latest accepted price. */
public record ComparisonResponse(
        Long productId,
        String title,
        String storeName,
        String currency,
        String url,
        BigDecimal latestPrice,
        Instant lastSeen,
        int similarityPercent) {
}

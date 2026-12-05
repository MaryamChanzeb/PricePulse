package com.pricepulse.dto;

import com.pricepulse.model.Verdict;

import java.math.BigDecimal;
import java.time.Instant;

/** One product in the dashboard's Compare search: its latest accepted price and its latest verdict. */
public record ProductSummaryResponse(
        Long productId,
        String title,
        String storeName,
        String url,
        String imageUrl,
        BigDecimal latestPrice,
        BigDecimal claimedOriginalPrice,
        Verdict verdict,
        Instant lastSeen) {
}

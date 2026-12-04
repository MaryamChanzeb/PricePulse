package com.pricepulse.dto;

import com.pricepulse.model.Verdict;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * One watchlist card (FR-33, wireframe Screen 2): name, store, current price, target, latest verdict, plus a short
 * summary of the last 30 days so the card can show the lowest and highest price and a small trend line.
 *
 * lowest30Days / highest30Days / trend30Days: accepted prices of the last 30 days (trend oldest first, at most 30);
 * empty when there is none. priceChecks / daysTracked: how far the product is towards a real verdict
 * ("Early Tracking 2 of 3 checks, day 1 of 7").
 */
public record WatchItemResponse(
        Long id,
        Long productId,
        String title,
        String storeName,
        String url,
        String imageUrl,
        BigDecimal currentPrice,
        BigDecimal targetPrice,
        boolean alertArmed,
        Verdict verdict,
        Instant createdAt,
        BigDecimal lowest30Days,
        BigDecimal highest30Days,
        List<BigDecimal> trend30Days,
        long priceChecks,
        long daysTracked) {
}

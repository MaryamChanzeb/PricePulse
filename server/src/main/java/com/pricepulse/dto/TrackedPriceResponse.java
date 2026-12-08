package com.pricepulse.dto;

import com.pricepulse.model.Verdict;

import java.math.BigDecimal;
import java.time.Instant;

/** The latest accepted price and verdict of one product, for the extension's background sync. */
public record TrackedPriceResponse(Long productId, BigDecimal price, BigDecimal claimedOriginalPrice, Instant observedAt,
                                   Verdict verdict) {
}

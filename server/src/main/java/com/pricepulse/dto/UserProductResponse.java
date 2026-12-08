package com.pricepulse.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** A product one user's extension recorded (admin "Extension users" breakdown). */
public record UserProductResponse(Long productId, String title, String storeName, String url, Instant lastSeen,
                                  long times, BigDecimal lastPrice) {
}

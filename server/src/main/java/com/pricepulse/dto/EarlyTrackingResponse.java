package com.pricepulse.dto;

import com.pricepulse.rules.EarlyAssessment;

/**
 * Shown with a NOT_ENOUGH_DATA verdict so a new product is not a dead end (cold start):
 * how long it is tracked ("Day 3 • 4 prices"; no number of checks is needed), a LOW-confidence first look at the claimed discount,
 * and the cheapest price of the same product at another store, if there is one.
 */
public record EarlyTrackingResponse(
        String confidence,
        int checks,
        long day,
        String progress,
        EarlyAssessment assessment,
        String reason,
        int otherStoreCount,
        ComparisonResponse cheapestElsewhere) {
}

package com.pricepulse.dto;

import com.pricepulse.rules.EarlyAssessment;

/**
 * Shown with a NOT_ENOUGH_DATA verdict so a new product is not a dead end (cold start):
 * how far tracking has got ("1 of 3 checks • Day 1 of 7"), a LOW-confidence first look at the claimed discount,
 * and the cheapest price of the same product at another store, if there is one.
 */
public record EarlyTrackingResponse(
        String confidence,
        int checks,
        int checksNeeded,
        int day,
        int daysNeeded,
        String progress,
        EarlyAssessment assessment,
        String reason,
        int otherStoreCount,
        ComparisonResponse cheapestElsewhere) {
}

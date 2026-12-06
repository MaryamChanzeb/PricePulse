package com.pricepulse.dto;

/**
 * Admin dashboard KPI cards. activeExtensionUsers: accounts that sent a price from the extension in the last
 * {@code activeDays} days.
 */
public record AdminOverviewResponse(long shoppers, long activeExtensionUsers, int activeDays, long trackedProducts,
                                    long observations, long flaggedWaiting, long supportedStores, long stores) {
}

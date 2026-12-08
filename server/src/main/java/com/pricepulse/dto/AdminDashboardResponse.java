package com.pricepulse.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The admin Overview dashboard. usageTracked is false until database/migrate-telemetry.sql has been run; usage
 * figures are then 0 and the page says so. Days are Pakistan days. moderation: status -> count of shopper prices.
 */
public record AdminDashboardResponse(Kpis kpis, List<DayActivity> activity, List<TopEntry> topProducts,
                                     List<TopEntry> topStores, Map<String, Long> moderation, boolean usageTracked) {

    public record Kpis(long extensionUsers, long activeToday, long onlineNow, long productsViewed,
                       long totalUsageSeconds, long flaggedWaiting) {
    }

    public record DayActivity(LocalDate day, long activeUsers, long productsViewed, long usageSeconds) {
    }

    /** A product (name = title, detail = store) or a store (name = store, detail = domain). */
    public record TopEntry(long id, String name, String detail, long count, long users) {
    }
}

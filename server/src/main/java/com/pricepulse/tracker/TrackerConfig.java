package com.pricepulse.tracker;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Settings of the automatic price tracker, read from application.properties (keys "pricepulse.tracker.*").
 * Like RuleConfig it is an immutable record, so nothing can change a limit while the server runs.
 * How often the tracker runs is set by pricepulse.tracker.interval (read by @Scheduled).
 */
@ConfigurationProperties(prefix = "pricepulse.tracker")
public record TrackerConfig(
        boolean enabled,                 // false = the 6-hourly run does nothing (admin "run now" still works)
        int maxProductsPerRun,           // at most this many pages per run (400)
        int maxPerStorePerRun,           // at most this many of them from one shop (100)
        int recentDays,                  // products with a price in this many days are re-checked (60)
        int retryAfterHours,             // a watched page tried less than this long ago is not tried again (5)
        int unwatchedEveryHours,         // a product nobody watches is read about once a day (20)
        long requestDelayMs,             // pause between two page requests, so a shop is never flooded (2000)
        int timeoutSeconds,              // per request (10)
        int maxPageKb,                   // larger pages are not read (3072)
        String userAgent,                // how the server introduces itself to shops
        List<String> allowedLocalHosts,  // local test addresses the server may read, e.g. localhost:8080
        boolean discoveryEnabled,        // new shop: read up to discoveryMaxProducts products from its sitemap
        int discoveryMaxProducts,        // 20
        boolean archiveEnabled,          // new product: look for older prices in the Internet Archive
        String archiveBaseUrl,           // https://web.archive.org
        int archiveLookbackDays,         // archived copies from the last 60 days
        int archiveMaxSnapshots) {       // at most 5 archived copies per product

    public TrackerConfig {
        allowedLocalHosts = allowedLocalHosts == null ? List.of() : List.copyOf(allowedLocalHosts);
    }
}

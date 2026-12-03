package com.pricepulse.service;

/**
 * Events ObservationService publishes while recording a shopper's price. Listeners run AFTER the shopper's
 * transaction has been saved, on a background thread, so the shopper's answer is never slowed down by other sites.
 */
public final class TrackerEvents {

    private TrackerEvents() {
    }

    /** A shop was seen for the first time: StoreDiscoveryService may read more of its products. */
    public record StoreAdded(Long storeId, String firstPageUrl) {
    }

    /** A product has fewer than 3 prices: ArchiveLookupService looks for older prices in the Internet Archive. */
    public record HistoryNeeded(Long productId) {
    }
}

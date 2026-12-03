package com.pricepulse.model;

/**
 * Where a recorded price came from.
 * SHOPPER: a logged-in shopper's extension saw it. TRACKER: the server re-read the product page itself
 * (ScheduledPriceTrackerService, StoreDiscoveryService). ARCHIVE: an older price read from an Internet Archive
 * (Wayback Machine) copy of the page (ArchiveLookupService).
 */
public enum ObservationSource {
    SHOPPER,
    TRACKER,
    ARCHIVE
}

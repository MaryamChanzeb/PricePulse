package com.pricepulse.dto;

/**
 * Result of looking for older prices of a product in the Internet Archive (POST /api/admin/products/{id}/archive-lookup).
 * copiesFound: archived copies listed by the archive; pricesAdded: prices read from them and added to the history.
 */
public record ArchiveLookupResponse(Long productId, int copiesFound, int pricesAdded, String message,
                                    VerdictResponse verdict) {
}

package com.pricepulse.dto;

/**
 * Result of reading a shop's sitemap for more products (POST /api/admin/stores/{id}/discover).
 * linksFound: product-like addresses found; pagesRead: pages tried; productsRecorded: prices saved.
 */
public record DiscoveryResponse(Long storeId, int linksFound, int pagesRead, int productsRecorded, String message) {
}

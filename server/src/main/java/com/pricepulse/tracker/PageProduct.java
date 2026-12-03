package com.pricepulse.tracker;

import java.math.BigDecimal;

/**
 * What a server-side page reader found on a product page: the same values the extension's adapters send.
 * claimedOriginalPrice is null when the page shows no higher "was" price. currency is null when unknown.
 */
public record PageProduct(String sku, String title, String imageUrl, BigDecimal price,
                          BigDecimal claimedOriginalPrice, boolean discountBadgeShown, String currency) {
}

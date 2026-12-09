package com.pricepulse.dto;

import com.pricepulse.model.Verdict;
import com.pricepulse.rules.SaleStory;

import java.math.BigDecimal;

/**
 * One product of the Sample Store as its shop page shows it now, with what Price Pulse says about it.
 * image: a product photo; fallbackImage: the shop's own drawing, shown when the photo cannot load.
 * stage: REGULAR, RAISED (made more expensive before a sale) or SALE. wasPrice and percentOff are null without a sale.
 */
public record SampleProductResponse(Long productId, String sku, String title, String category, String description,
                                    String page, String image, String fallbackImage,
                                    BigDecimal regularPrice, BigDecimal price,
                                    BigDecimal wasPrice, Integer percentOff, String stage, Verdict verdict,
                                    SaleStory saleStory) {
}

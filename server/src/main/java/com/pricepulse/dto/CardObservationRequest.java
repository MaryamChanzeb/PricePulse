package com.pricepulse.dto;

import java.util.List;

/**
 * POST /api/observations/cards: the product cards the extension found on one page of a shop (a collection grid,
 * search results, "you may also like"). Each card is a price of the product its link leads to, recorded without the
 * shopper pressing Watch and whether or not it is on sale. Prices are Strings for the same reason as in
 * ObservationRequest. sku is empty when the card does not show one (most shops).
 */
public record CardObservationRequest(String pageUrl, List<Card> cards) {

    public record Card(String url, String sku, String title, String imageUrl, String price,
                       String claimedOriginalPrice, String currency) {
    }
}

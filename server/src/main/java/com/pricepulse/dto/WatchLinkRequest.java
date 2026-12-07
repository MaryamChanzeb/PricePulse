package com.pricepulse.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Body of POST /api/watchlist/by-link. Without a target the server sets it 5% below the price on the page. */
public record WatchLinkRequest(
        @NotBlank(message = "Paste the address of a product page")
        @Size(max = 1000, message = "This address is too long")
        String url,

        @Positive(message = "Target price must be greater than zero")
        @DecimalMax(value = "10000000", message = "Target price is too high")
        BigDecimal targetPrice) {
}

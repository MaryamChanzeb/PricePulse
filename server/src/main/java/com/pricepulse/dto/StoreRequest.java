package com.pricepulse.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of POST /api/admin/stores (FR-38, UC7). Currency is optional (PKR). */
public record StoreRequest(
        @NotBlank(message = "Store name is required")
        @Size(max = 100, message = "Store name must be at most 100 characters")
        String name,

        @NotBlank(message = "Domain is required")
        @Size(max = 255, message = "Domain is too long")
        String domain,

        String currency) {
}

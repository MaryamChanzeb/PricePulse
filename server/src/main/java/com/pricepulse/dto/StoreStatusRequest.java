package com.pricepulse.dto;

import jakarta.validation.constraints.NotNull;

/** Body of PUT /api/admin/stores/{id}: enable (true) or disable (false) a store (FR-38). */
public record StoreStatusRequest(@NotNull(message = "supported must be true or false") Boolean supported) {
}

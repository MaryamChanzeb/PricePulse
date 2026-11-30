package com.pricepulse.dto;

import jakarta.validation.constraints.NotBlank;

/** Body of PUT /api/admin/observations/{id}: "APPROVE" or "REJECT" (FR-37). */
public record DecisionRequest(@NotBlank(message = "Decision is required") String decision) {
}

package com.pricepulse.dto;

import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.Verdict;

import java.util.List;

/**
 * Answer to POST /api/observations/cards, one result per card in the order sent.
 * A card that could not be recorded has productId null and an error message; the other cards are still recorded.
 */
public record CardObservationResponse(int recorded, List<Result> results) {

    public record Result(String url, Long productId, ObservationStatus status, boolean duplicate, Verdict verdict,
                         String error) {
    }
}

package com.pricepulse.dto;

import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.Verdict;
import com.pricepulse.rules.ConfidenceFinding;
import com.pricepulse.rules.SaleStory;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A verdict as JSON (FR-21): the word, a plain reason, the claimed and the real discount percent,
 * the cold-start details (only for NOT_ENOUGH_DATA) how confident the verdict is (HIGH / MEDIUM /
 * EARLY) and, during a sale, what the price did before it (SaleStory).
 */
public record VerdictResponse(
        Long productId,
        Verdict verdict,
        String reason,
        BigDecimal realDiscountPct,
        BigDecimal claimedDiscountPct,
        Instant createdAt,
        EarlyTrackingResponse earlyTracking,
        ConfidenceFinding confidence,
        SaleStory saleStory) {

    public static VerdictResponse from(DiscountVerdict saved) {
        return new VerdictResponse(saved.getProduct().getId(), saved.getVerdict(), saved.getReason(),
                saved.getRealDiscountPct(), saved.getClaimedDiscountPct(), saved.getCreatedAt(), null, null, null);
    }

    /** For a product that has never been analysed (for example its only price is FLAGGED). */
    public static VerdictResponse notAnalysedYet(Long productId) {
        return new VerdictResponse(productId, Verdict.NOT_ENOUGH_DATA,
                "No price has been analysed for this product yet.", null, null, null, null, null, null);
    }

    /** The same verdict with the cold-start details added (only used for NOT_ENOUGH_DATA). */
    public VerdictResponse withEarlyTracking(EarlyTrackingResponse early) {
        return new VerdictResponse(productId, verdict, reason, realDiscountPct, claimedDiscountPct, createdAt, early,
                confidence, saleStory);
    }

    /** The same verdict with its confidence added. */
    public VerdictResponse withConfidence(ConfidenceFinding finding) {
        return new VerdictResponse(productId, verdict, reason, realDiscountPct, claimedDiscountPct, createdAt,
                earlyTracking, finding, saleStory);
    }

    /** The same verdict with what the price did before the current sale (null when no sale is on). */
    public VerdictResponse withSaleStory(SaleStory story) {
        return new VerdictResponse(productId, verdict, reason, realDiscountPct, claimedDiscountPct, createdAt,
                earlyTracking, confidence, story);
    }
}

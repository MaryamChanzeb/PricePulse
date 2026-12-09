package com.pricepulse.rules;

import com.pricepulse.model.ObservationSource;
import com.pricepulse.model.PriceObservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The part of an observation the rules need. The rules work on these small read-only records instead of
 * entities, so they can be tested with prepared price histories and no database (NFR-08).
 */
public record PricePoint(BigDecimal price, BigDecimal claimedOriginalPrice, boolean discountBadgeShown, Instant observedAt,
                         boolean seenByShopper) {

    /** A price a shopper saw on the page. */
    public PricePoint(BigDecimal price, BigDecimal claimedOriginalPrice, boolean discountBadgeShown, Instant observedAt) {
        this(price, claimedOriginalPrice, discountBadgeShown, observedAt, true);
    }

    public static PricePoint from(PriceObservation observation) {
        return new PricePoint(observation.getPrice(), observation.getClaimedOriginalPrice(),
                observation.isDiscountBadgeShown(), observation.getObservedAt(),
                observation.getSource() == ObservationSource.SHOPPER
                        || observation.getProduct().getStore().isSampleStore()); // set by the server itself: nothing is missed
    }

    /** True when the page showed a sale: a crossed-out price or a discount badge. */
    public boolean showsDiscount() {
        return claimedOriginalPrice != null || discountBadgeShown;
    }

    /**
     * The server can miss a crossed-out price (bug B14). When it reads the same price a shopper saw on sale, the sale is
     * still on, so this point takes over that "was" price; otherwise every background check would "end" the sale.
     * @param history newest first
     */
    public PricePoint withClaimFrom(List<PricePoint> history) {
        if (seenByShopper || showsDiscount()) {
            return this;
        }
        for (PricePoint point : history) {
            if (point.observedAt().isAfter(observedAt)) {
                continue;
            }
            if (point.price().compareTo(price) != 0 || point.isRegularPrice()) {
                return this;
            }
            if (point.showsDiscount()) {
                return new PricePoint(price, point.claimedOriginalPrice(), point.discountBadgeShown(), observedAt, false);
            }
        }
        return this;
    }

    /**
     * True when we know the product was NOT on sale. The server reads a page without showing it, so it can miss a
     * crossed-out price; only a check in the shopper's browser counts as proof of the regular price (bug B14).
     */
    public boolean isRegularPrice() {
        return seenByShopper && !showsDiscount();
    }
}

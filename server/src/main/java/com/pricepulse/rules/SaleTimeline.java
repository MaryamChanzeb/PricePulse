package com.pricepulse.rules;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The prices around the start of a sale, used by PreSaleHikeRule (FR-17) and by SaleStory:
 *  1. Sale start = when the current price first appeared (walk back while the price stays the same).
 *  2. Window = the days before the sale start. Peak = highest price inside the window.
 *  3. Base = the last price before the window (the price "before the rise"); if there is none,
 *     the oldest price inside the window.
 *  4. lastBefore = the last price before the sale started.
 */
record SaleTimeline(PricePoint base, PricePoint peak, PricePoint lastBefore, Instant saleStart) {

    /** @param history newest first. Empty when no price from before the sale is known. */
    static Optional<SaleTimeline> of(List<PricePoint> history, PricePoint snapshot, int windowDays) {
        Instant saleStart = snapshot.observedAt();
        for (PricePoint point : history) {
            if (point.observedAt().isAfter(snapshot.observedAt())) {
                continue;
            }
            if (point.price().compareTo(snapshot.price()) != 0) {
                break;
            }
            if (point.observedAt().isBefore(saleStart)) {
                saleStart = point.observedAt();
            }
        }

        Instant windowStart = saleStart.minus(Duration.ofDays(windowDays));
        PricePoint peak = null;
        PricePoint oldestInWindow = null;
        PricePoint base = null;
        PricePoint lastBefore = null;
        for (PricePoint point : history) {
            Instant time = point.observedAt();
            if (!time.isBefore(saleStart)) {
                continue; // the sale itself
            }
            if (lastBefore == null) {
                lastBefore = point;
            }
            if (!time.isBefore(windowStart)) {
                if (peak == null || point.price().compareTo(peak.price()) >= 0) {
                    peak = point; // for equal prices the older one: when the rise happened
                }
                oldestInWindow = point; // newest first, so the last one seen is the oldest
            } else {
                base = point; // first point older than the window
                break;
            }
        }
        if (base == null) {
            base = oldestInWindow;
        }
        if (peak == null) {
            peak = base; // no price in the window (seen once, weeks ago): no rise is known
        }
        return base == null ? Optional.empty() : Optional.of(new SaleTimeline(base, peak, lastBefore, saleStart));
    }

    /** rise >= percent   <=>   (peak - base) * 100 >= base * percent   (exact, no rounding) */
    boolean roseAtLeast(int percent) {
        BigDecimal rise = peak.price().subtract(base.price()).multiply(Prices.HUNDRED);
        return rise.compareTo(base.price().multiply(BigDecimal.valueOf(percent))) >= 0;
    }
}

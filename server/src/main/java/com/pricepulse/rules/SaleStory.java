package com.pricepulse.rules;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What the price did before the sale that is on now, with exact numbers: the earlier price, the raised price just
 * before the sale (only when it rose by at least hike-percent) and the sale price, next to what the store claims.
 * Shown on the badge, in the popover, on the product page and in e-mails. The earlier price is the one
 * before the rise, or without a rise the last price before the sale.
 *
 * @param peakPrice      null when the price was not raised before the sale
 * @param claimedPct     the discount the store claims, null when it shows no "was" price
 * @param realPct        how far the sale price is below the earlier price (negative: it is higher)
 * @param summary        the same in one or two plain sentences
 */
public record SaleStory(BigDecimal earlierPrice, Instant earlierAt, BigDecimal peakPrice, Instant peakAt,
                        BigDecimal salePrice, Instant saleSince, BigDecimal claimedPrice, BigDecimal claimedPct,
                        BigDecimal realPct, String summary) {

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).withZone(ZoneId.of("Asia/Karachi"));

    /**
     * @param history accepted prices, newest first; the first one is the price now
     * @return empty when no sale is on, or when no price from before the sale is known
     */
    public static Optional<SaleStory> of(List<PricePoint> history, RuleConfig config) {
        if (history.isEmpty()) {
            return Optional.empty();
        }
        PricePoint now = history.get(0).withClaimFrom(history);
        if (!now.showsDiscount()) {
            return Optional.empty();
        }

        // The same price was already charged without a sale: only the "was" price is new.
        PricePoint sameWithoutSale = null;
        Instant saleSince = now.observedAt();
        for (PricePoint point : history) {
            if (point.price().compareTo(now.price()) != 0) {
                break;
            }
            if (point.isRegularPrice()) {
                sameWithoutSale = point;
                break;
            }
            saleSince = point.observedAt();
        }
        if (sameWithoutSale != null) {
            return Optional.of(build(sameWithoutSale, null, now, saleSince));
        }
        return SaleTimeline.of(history, now, config.hikeWindowDays()).map(line -> line.roseAtLeast(config.hikePercent())
                ? build(line.base(), line.peak(), now, line.saleStart())
                : build(line.lastBefore(), null, now, line.saleStart()));
    }

    private static SaleStory build(PricePoint earlier, PricePoint peak, PricePoint now, Instant saleSince) {
        BigDecimal claimed = now.claimedOriginalPrice();
        BigDecimal claimedPct = claimed == null ? null : Prices.percentBelow(claimed, now.price());
        BigDecimal realPct = Prices.percentBelow(earlier.price(), now.price());

        StringBuilder text = new StringBuilder(Prices.rs(earlier.price())).append(" on ").append(DAY.format(earlier.observedAt()));
        if (peak != null) {
            text.append(", raised to ").append(Prices.rs(peak.price())).append(" by ").append(DAY.format(peak.observedAt()));
        }
        text.append(", now ").append(Prices.rs(now.price())).append(" on sale. ");
        if (claimedPct != null) {
            text.append("The store claims ").append(Prices.percentText(claimedPct)).append(" off; ");
        }
        text.append(claimedPct == null ? "Compared" : "compared").append(" with the earlier price it is ");
        if (realPct.signum() > 0) {
            text.append(Prices.percentText(realPct)).append(" cheaper.");
        } else if (realPct.signum() == 0) {
            text.append("not cheaper at all.");
        } else {
            text.append(Prices.percentText(realPct.negate())).append(" more expensive.");
        }
        return new SaleStory(earlier.price(), earlier.observedAt(), peak == null ? null : peak.price(),
                peak == null ? null : peak.observedAt(), now.price(), saleSince, claimed, claimedPct, realPct, text.toString());
    }
}

package com.pricepulse.rules;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * Cold start: a first look at the claimed discount while a product has less than 7 days of history, or no
 * price from before its sale (FR-15), so the shopper still gets some help on a new product. The result is always LOW confidence and is
 * never saved as a verdict; the real rules (DiscountRule) take over once there is enough history.
 *
 * It uses what is already known, in this order (the first warning wins):
 *  1. the "was" price is more than inflated-margin-percent above every earlier REGULAR price (a check that showed
 *     no sale) of this product (like FR-16);
 *  2. an earlier price was more than hike-percent below today's sale price (like FR-17);
 *  3. the "was" price is more than inflated-margin-percent above every price at the other stores (cross-store);
 *  4. the claimed discount is early-large-claim-percent or more (very large claims are often inflated).
 */
@Component
public class EarlyDiscountCheck {

    private final RuleConfig config;

    public EarlyDiscountCheck(RuleConfig config) {
        this.config = config;
    }

    /**
     * @param earlier          the product's earlier ACCEPTED prices (without the snapshot), any order
     * @param snapshot         the price on the page now
     * @param otherStorePrices latest prices of the same product at other stores (may be empty)
     */
    public EarlyFinding evaluate(List<PricePoint> earlier, PricePoint snapshot, List<BigDecimal> otherStorePrices) {
        BigDecimal claimed = snapshot.claimedOriginalPrice();
        if (claimed == null || claimed.compareTo(snapshot.price()) <= 0) {
            return new EarlyFinding(EarlyAssessment.NO_DISCOUNT_CLAIMED,
                    "This page shows no crossed-out price, so there is no discount to check yet. "
                            + "Price Pulse is recording the price.");
        }
        BigDecimal claimedPct = Prices.percentBelow(claimed, snapshot.price());

        // Only earlier checks WITHOUT a sale on show tell us the regular price; a check of the same sale says nothing.
        List<PricePoint> regular = earlier.stream().filter(PricePoint::isRegularPrice).toList();
        if (!regular.isEmpty()) {
            BigDecimal highest = highestPrice(regular);
            if (isMoreThanPercentAbove(claimed, highest, config.inflatedMarginPercent())) {
                return suspicious("The \"was\" price " + Prices.rs(claimed) + " is higher than the regular price seen "
                        + "before (highest " + Prices.rs(highest) + " in " + regular.size() + " check(s) without a sale).");
            }
        }
        if (!earlier.isEmpty()) {
            BigDecimal lowest = lowestPrice(earlier);
            if (isMoreThanPercentAbove(snapshot.price(), lowest, config.hikePercent())) {
                return suspicious("Earlier this product cost " + Prices.rs(lowest) + ", less than today's sale price "
                        + Prices.rs(snapshot.price()) + ".");
            }
        }
        if (!otherStorePrices.isEmpty()) {
            BigDecimal highestElsewhere = otherStorePrices.stream().max(BigDecimal::compareTo).orElseThrow();
            if (isMoreThanPercentAbove(claimed, highestElsewhere, config.inflatedMarginPercent())) {
                return suspicious("Other stores sell this product for " + Prices.rs(highestElsewhere)
                        + " or less, well below the \"was\" price " + Prices.rs(claimed) + ".");
            }
        }
        if (claimedPct.compareTo(BigDecimal.valueOf(config.earlyLargeClaimPercent())) >= 0) {
            return suspicious("A claimed discount of " + Prices.percentText(claimedPct)
                    + " is unusually large; such \"was\" prices are often inflated.");
        }

        String support;
        if (!otherStorePrices.isEmpty()) {
            support = " and other stores' prices support the \"was\" price";
        } else if (!earlier.isEmpty()) {
            support = " and matches the earlier prices";
        } else {
            support = "";
        }
        return new EarlyFinding(EarlyAssessment.LOOKS_FAIR, "Nothing suspicious so far: the claimed "
                + Prices.percentText(claimedPct) + " off is not unusually large" + support + ".");
    }

    private static EarlyFinding suspicious(String reason) {
        return new EarlyFinding(EarlyAssessment.LOOKS_SUSPICIOUS, reason);
    }

    /** value > base * (100 + percent) / 100, compared exactly (no division or rounding, see bug B2). */
    private static boolean isMoreThanPercentAbove(BigDecimal value, BigDecimal base, int percent) {
        return value.multiply(Prices.HUNDRED).compareTo(base.multiply(BigDecimal.valueOf(100L + percent))) > 0;
    }

    private static BigDecimal highestPrice(List<PricePoint> points) {
        return points.stream().map(PricePoint::price).max(BigDecimal::compareTo).orElseThrow();
    }

    private static BigDecimal lowestPrice(List<PricePoint> points) {
        return points.stream().map(PricePoint::price).min(BigDecimal::compareTo).orElseThrow();
    }
}

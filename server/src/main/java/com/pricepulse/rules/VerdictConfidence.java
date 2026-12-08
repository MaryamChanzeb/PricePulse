package com.pricepulse.rules;

import com.pricepulse.model.Verdict;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Multi-signal confidence of a verdict. A verdict is only as good as the history behind it, so four signals are
 * combined into points:
 *  1. history length: at least perpetual-lookback-days (30) of history = 2 points, at least min-history-days (7) = 1;
 *  2. number of checks: at least perpetual-min-observations (5) accepted prices = 1 point;
 *  3. other stores: the median price at other stores agrees with the verdict = 1 point, disagrees = minus 1;
 *  4. claimed discount: a GENUINE verdict on a claim of early-large-claim-percent (50%) or more = minus 1
 *     (very large claims deserve a second look).
 * 3 or more points = HIGH, otherwise MEDIUM. NOT_ENOUGH_DATA is always EARLY.
 */
@Component
public class VerdictConfidence {

    /** A price within this percent above the other-store median still counts as "in line" for a genuine deal. */
    static final int CROSS_STORE_MARGIN_PERCENT = 5;
    private static final int HIGH_POINTS = 3;

    private final RuleConfig config;

    public VerdictConfidence(RuleConfig config) {
        this.config = config;
    }

    /**
     * @param verdict          the verdict to rate
     * @param checks           number of accepted prices of the product
     * @param historyDays      days between the first accepted price and now
     * @param currentPrice     the latest accepted price (null if none)
     * @param claimedPercent   the claimed discount percent of the verdict (null if no "was" price)
     * @param otherStorePrices latest prices of the same product at other stores (may be empty)
     */
    public ConfidenceFinding assess(Verdict verdict, int checks, long historyDays, BigDecimal currentPrice,
                                    BigDecimal claimedPercent, List<BigDecimal> otherStorePrices) {
        List<String> signals = new ArrayList<>();
        if (verdict == null || verdict == Verdict.NOT_ENOUGH_DATA) {
            signals.add("Tracked automatically: " + checks + (checks == 1 ? " price" : " prices") + " over " + historyDays
                    + (historyDays == 1 ? " day" : " days") + " so far.");
            return new ConfidenceFinding(ConfidenceLevel.EARLY, signals);
        }

        int points = 0;
        if (historyDays >= config.perpetualLookbackDays()) {
            points += 2;
            signals.add("Long history: " + historyDays + " days of prices.");
        } else if (historyDays >= config.minHistoryDays()) {
            points += 1;
            signals.add("Short history: " + historyDays + " days of prices (" + config.perpetualLookbackDays()
                    + " gives high confidence).");
        } else {
            signals.add("Very short history: " + historyDays + " days of prices.");
        }

        if (checks >= config.perpetualMinObservations()) {
            points += 1;
            signals.add(checks + " price checks.");
        } else {
            signals.add("Only " + checks + " price checks.");
        }

        List<BigDecimal> others = otherStorePrices == null ? List.of() : otherStorePrices;
        if (others.isEmpty() || currentPrice == null) {
            signals.add("No other store sells this product, so there is no cross-store check.");
        } else {
            BigDecimal median = Prices.median(others);
            Boolean agrees = agreesWithOtherStores(verdict, currentPrice, median);
            if (agrees == null) {
                signals.add("Other stores: median " + Prices.rs(median) + ".");
            } else if (agrees) {
                points += 1;
                signals.add("Other stores agree: median price " + Prices.rs(median) + ".");
            } else {
                points -= 1;
                signals.add("Other stores disagree: median price " + Prices.rs(median) + ".");
            }
        }

        if (verdict == Verdict.GENUINE && claimedPercent != null
                && claimedPercent.compareTo(BigDecimal.valueOf(config.earlyLargeClaimPercent())) >= 0) {
            points -= 1;
            signals.add("Unusually large claimed discount (" + Prices.percentText(claimedPercent) + ").");
        }

        ConfidenceLevel level = points >= HIGH_POINTS ? ConfidenceLevel.HIGH : ConfidenceLevel.MEDIUM;
        return new ConfidenceFinding(level, signals);
    }

    /**
     * GENUINE agrees when the price is not more than 5% above the other-store median; an inflated or permanent sale
     * agrees when the price is not below the median (the "sale" is not really cheaper). Null: no opinion.
     */
    static Boolean agreesWithOtherStores(Verdict verdict, BigDecimal price, BigDecimal median) {
        BigDecimal limit = median.multiply(BigDecimal.valueOf(100 + CROSS_STORE_MARGIN_PERCENT))
                .divide(Prices.HUNDRED);
        return switch (verdict) {
            case GENUINE -> price.compareTo(limit) <= 0;
            case INFLATED_ORIGINAL, PRICE_HIKE_BEFORE_SALE, PERPETUAL_SALE -> price.compareTo(median) >= 0;
            default -> null;
        };
    }
}

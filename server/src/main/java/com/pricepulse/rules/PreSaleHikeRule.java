package com.pricepulse.rules;

import com.pricepulse.model.Verdict;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * FR-17 / SDS 4.2: the store raised the price by at least 15% in the 14 days before the sale price
 * appeared, and the "sale" price is not lower than the price before the rise.
 *
 * SaleTimeline finds the sale start, the peak and the base price.
 * Problem if peak is at least 15% above base AND the sale price is not lower than base.
 */
@Component
public class PreSaleHikeRule extends DiscountRule {

    public PreSaleHikeRule(RuleConfig config) {
        super(config);
    }

    @Override
    public Optional<Finding> evaluate(List<PricePoint> history, PricePoint snapshot) {
        if (!snapshot.showsDiscount()) {
            return Optional.empty(); // only a page that shows a sale can be a "raise then reduce" trick
        }
        BigDecimal salePrice = snapshot.price();
        Optional<SaleTimeline> timeline = SaleTimeline.of(history, snapshot, config.hikeWindowDays());
        if (timeline.isEmpty()) {
            return Optional.empty(); // no price from before the sale
        }
        BigDecimal base = timeline.get().base().price();
        BigDecimal peak = timeline.get().peak().price();
        if (!timeline.get().roseAtLeast(config.hikePercent()) || salePrice.compareTo(base) < 0) {
            return Optional.empty();
        }
        String reason = "The price was raised from " + Prices.rs(base) + " to " + Prices.rs(peak)
                + " in the " + config.hikeWindowDays() + " days before this sale, and the sale price "
                + Prices.rs(salePrice) + " is not lower than before the rise.";
        return Optional.of(new Finding(Verdict.PRICE_HIKE_BEFORE_SALE, reason));
    }
}

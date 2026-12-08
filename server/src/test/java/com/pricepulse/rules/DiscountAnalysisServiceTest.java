package com.pricepulse.rules;

import com.pricepulse.TestRules;
import com.pricepulse.model.Verdict;
import com.pricepulse.service.DiscountAnalysisService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The six prepared price histories (one per verdict, plus a tie between two rules) run through the
 * real rule list, exactly as DiscountAnalysisService uses them. FR-15 to FR-21. No database.
 */
class DiscountAnalysisServiceTest {

    private final RuleConfig config = TestRules.defaults();
    private final DiscountAnalysisService service = new DiscountAnalysisService(
            List.of(new InflatedOriginalPriceRule(config), new PreSaleHikeRule(config), new PerpetualSaleRule(config)),
            config, null, null);

    @Test
    void history1GenuineDiscount() {
        History h = new History().every(5, 40, "1000", null, false);
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("800", "1000", true));

        assertThat(result.verdict()).isEqualTo(Verdict.GENUINE);
        assertThat(result.realDiscountPct()).isEqualByComparingTo("20.00");   // median 1000 -> 800
        assertThat(result.claimedDiscountPct()).isEqualByComparingTo("20.00");
        assertThat(result.reason()).contains("20% below the 30-day median of Rs 1,000");
    }

    @Test
    void history2InflatedOriginalPrice() {
        History h = new History().every(5, 40, "1000", null, false);
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("950", "2000", true));

        assertThat(result.verdict()).isEqualTo(Verdict.INFLATED_ORIGINAL);
        assertThat(result.claimedDiscountPct()).isEqualByComparingTo("52.50");
        assertThat(result.realDiscountPct()).isEqualByComparingTo("5.00");
    }

    @Test
    void history3PriceHikeBeforeSale() {
        History h = new History().at(40, "1000").at(35, "1000").at(30, "1000").at(25, "1000")
                .at(20, "1000").at(16, "1000")                       // normal price
                .at(12, "1200").at(8, "1200").at(3, "1200");         // raised 12 days ago
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("1000", "1200", true));

        assertThat(result.verdict()).isEqualTo(Verdict.PRICE_HIKE_BEFORE_SALE);
    }

    @Test
    void history4PerpetualSale() {
        History h = new History().every(4, 40, "500", "520", true); // "sale" every time for 40 days
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("500", "520", true));

        assertThat(result.verdict()).isEqualTo(Verdict.PERPETUAL_SALE);
    }

    @Test
    void history5NotEnoughData() {
        History shortSpan = new History().at(5, "1000").at(3, "1000").at(1, "1000"); // 4 points but only 5 days
        VerdictResult result = service.evaluate(shortSpan.newestFirst(), shortSpan.now("900", "1000", true));
        assertThat(result.verdict()).isEqualTo(Verdict.NOT_ENOUGH_DATA);
        assertThat(result.realDiscountPct()).isNull();
        assertThat(result.reason()).contains("4 price(s) over 5 day(s)");
    }

    @Test
    void history6TieBetweenTwoRulesHighestPriorityWins() {
        // Always on "sale" (perpetual) AND the claimed price was never charged (inflated): FR-20 -> INFLATED_ORIGINAL
        History h = new History().every(4, 40, "500", "900", true);
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("500", "900", true));

        assertThat(result.verdict()).isEqualTo(Verdict.INFLATED_ORIGINAL);
    }

    @Test
    void noNumberOfChecksIsNeededTwoPricesSevenDaysApartAreEnough() {
        History h = new History().at(7, "1000");
        assertThat(service.evaluate(h.newestFirst(), h.now("800", "1000", true)).verdict()).isEqualTo(Verdict.GENUINE);

        History fake = new History().at(30, "1000");
        assertThat(service.evaluate(fake.newestFirst(), fake.now("950", "2000", true)).verdict())
                .isEqualTo(Verdict.INFLATED_ORIGINAL);
    }

    @Test
    void aProductFirstSeenDuringItsSaleIsNotCalledInflatedWithoutAnEarlierPrice() {
        History h = new History().at(12, "700", "1000", true).at(6, "700", "1000", true);
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("700", "1000", true));

        assertThat(result.verdict()).isEqualTo(Verdict.NOT_ENOUGH_DATA);
        assertThat(result.reason()).contains("on sale since Price Pulse first saw it 12 days ago");
    }

    @Test
    void aSaleThatIsNotCheaperThanBeforeIsNeverGenuineEvenWhenTheRiseWasLongAgo() {
        History h = new History().at(60, "5000").at(36, "6500").at(30, "5000"); // Rs 6,500 was really charged once
        VerdictResult result = service.evaluate(h.newestFirst(), h.now("5200", "6500", true));

        assertThat(result.verdict()).isEqualTo(Verdict.INFLATED_ORIGINAL);
        assertThat(result.reason()).contains("not lower than the price before the sale (Rs 5,000)");
    }

    @Test
    void aSmallRiseBeforeARealReductionStaysGenuine() {
        History h = new History().at(30, "5000").at(10, "5500"); // +10%: below the 15% of FR-17
        assertThat(service.evaluate(h.newestFirst(), h.now("5200", "5500", true)).verdict()).isEqualTo(Verdict.GENUINE);
        assertThat(SaleStory.of(h.newestFirst(), config).orElseThrow().earlierPrice()).isEqualByComparingTo("5500");
    }

    @Test
    void aBackgroundCheckThatMissesTheWasPriceDoesNotEndTheSale() {
        History h = new History().at(30, "1000").at(2, "950", "2000", true);
        PricePoint byServer = new PricePoint(new BigDecimal("950"), null, false, History.NOW, false);
        List<PricePoint> history = new ArrayList<>(h.newestFirst());
        history.add(0, byServer);

        VerdictResult result = service.evaluate(history, byServer);

        assertThat(result.verdict()).isEqualTo(Verdict.INFLATED_ORIGINAL);
        assertThat(result.claimedDiscountPct()).isEqualByComparingTo("52.50");
    }
}

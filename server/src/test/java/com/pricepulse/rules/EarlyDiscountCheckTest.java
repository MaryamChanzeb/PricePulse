package com.pricepulse.rules;

import com.pricepulse.TestRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Cold start: the LOW-confidence first look at a discount before there is enough history (no database). */
class EarlyDiscountCheckTest {

    private final EarlyDiscountCheck check = new EarlyDiscountCheck(TestRules.defaults());

    private static PricePoint page(String price, String claimed) {
        return new PricePoint(new BigDecimal(price), claimed == null ? null : new BigDecimal(claimed),
                claimed != null, Instant.parse("2026-11-26T12:00:00Z"));
    }

    private static PricePoint earlier(String price) {
        return new PricePoint(new BigDecimal(price), null, false, Instant.parse("2026-11-24T12:00:00Z"));
    }

    private static List<BigDecimal> prices(String... values) {
        return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    void noCrossedOutPriceMeansNothingToJudge() {
        EarlyFinding finding = check.evaluate(List.of(), page("1500", null), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.NO_DISCOUNT_CLAIMED);
    }

    @Test
    void firstVisitWithAModestClaimLooksFair() {
        EarlyFinding finding = check.evaluate(List.of(), page("3600", "3999"), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_FAIR);
        assertThat(finding.reason()).contains("10% off");
    }

    @Test
    void firstVisitWithAHugeClaimLooksSuspicious() {
        EarlyFinding finding = check.evaluate(List.of(), page("2999", "7999"), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_SUSPICIOUS);
        assertThat(finding.reason()).contains("62.5%").contains("unusually large");
    }

    @Test
    void claimOfExactlyFiftyPercentIsAlreadySuspicious() {
        assertThat(check.evaluate(List.of(), page("1000", "2000"), List.of()).assessment())
                .isEqualTo(EarlyAssessment.LOOKS_SUSPICIOUS);
        assertThat(check.evaluate(List.of(), page("1001", "2000"), List.of()).assessment())
                .isEqualTo(EarlyAssessment.LOOKS_FAIR);
    }

    @Test
    void wasPriceAboveEveryEarlierPriceLooksSuspicious() {
        EarlyFinding finding = check.evaluate(List.of(earlier("5000")), page("4500", "6000"), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_SUSPICIOUS);
        assertThat(finding.reason()).contains("higher than the regular price seen before").contains("Rs 5,000");
    }

    @Test
    void anEarlierCheckOfTheSameSaleDoesNotCountAsTheRegularPrice() {
        // Found in the browser test: the 2nd visit to a sale page turned "fair" into "suspicious".
        PricePoint sameSaleBefore = new PricePoint(new BigDecimal("3600"), new BigDecimal("3999"), true,
                Instant.parse("2026-11-25T12:00:00Z"));
        EarlyFinding finding = check.evaluate(List.of(sameSaleBefore), page("3600", "3999"), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_FAIR);
    }

    @Test
    void wasPriceWithinTenPercentOfEarlierPriceIsFair() {
        EarlyFinding finding = check.evaluate(List.of(earlier("5000")), page("4500", "5500"), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_FAIR);
    }

    @Test
    void earlierPriceBelowTodaysSalePriceLooksSuspicious() {
        EarlyFinding finding = check.evaluate(List.of(earlier("4000"), earlier("5000")), page("4700", "5000"), List.of());
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_SUSPICIOUS);
        assertThat(finding.reason()).contains("Earlier this product cost Rs 4,000");
    }

    @Test
    void otherStoresFarBelowTheWasPriceLookSuspicious() {
        EarlyFinding finding = check.evaluate(List.of(), page("6000", "9999"), prices("6199", "6300"));
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_SUSPICIOUS);
        assertThat(finding.reason()).contains("Other stores sell this product for Rs 6,300 or less");
    }

    @Test
    void otherStoresNearTheWasPriceSupportIt() {
        EarlyFinding finding = check.evaluate(List.of(), page("3600", "3999"), prices("3950", "3999"));
        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_FAIR);
        assertThat(finding.reason()).contains("other stores' prices support");
    }

    @Test
    void aPriceReadByTheServerIsNotProofOfTheRegularPrice() {
        PricePoint readByServer = new PricePoint(new BigDecimal("3490"), null, false, Instant.parse("2026-12-07T12:00:00Z"), false);

        EarlyFinding finding = check.evaluate(List.of(readByServer), page("3490", "4990"), List.of());

        assertThat(finding.assessment()).isEqualTo(EarlyAssessment.LOOKS_FAIR); // bug B14: was "looks suspicious"
    }
}

package com.pricepulse.rules;

import com.pricepulse.TestRules;
import com.pricepulse.model.Verdict;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Multi-signal confidence: history length, number of checks, other stores and unusual claims. */
class VerdictConfidenceTest {

    private final VerdictConfidence confidence = new VerdictConfidence(TestRules.defaults());

    private static BigDecimal rs(String value) {
        return new BigDecimal(value);
    }

    @Test
    void notEnoughDataIsAlwaysEarly() {
        ConfidenceFinding finding = confidence.assess(Verdict.NOT_ENOUGH_DATA, 2, 3, rs("1000"), null, List.of());
        assertThat(finding.level()).isEqualTo(ConfidenceLevel.EARLY);
        assertThat(finding.signals()).singleElement().asString().contains("2 prices over");
    }

    @Test
    void longHistoryWithManyChecksIsHigh() {
        ConfidenceFinding finding = confidence.assess(Verdict.GENUINE, 8, 45, rs("1000"), rs("20"), List.of());
        assertThat(finding.level()).isEqualTo(ConfidenceLevel.HIGH);
        assertThat(finding.signals()).anyMatch(text -> text.contains("No other store"));
    }

    @Test
    void sevenDaysWithThreeChecksIsMedium() {
        ConfidenceFinding finding = confidence.assess(Verdict.GENUINE, 3, 7, rs("1000"), rs("20"), List.of());
        assertThat(finding.level()).isEqualTo(ConfidenceLevel.MEDIUM);
    }

    @Test
    void otherStoresThatAgreeRaiseShortHistoryToHigh() {
        // 7 days (1) + 5 checks (1) + other stores at about the same price agree with GENUINE (1) = 3
        ConfidenceFinding finding = confidence.assess(Verdict.GENUINE, 5, 7, rs("1000"),
                rs("20"), List.of(rs("1020"), rs("1100")));
        assertThat(finding.level()).isEqualTo(ConfidenceLevel.HIGH);
        assertThat(finding.signals()).anyMatch(text -> text.startsWith("Other stores agree"));
    }

    @Test
    void otherStoresThatAreMuchCheaperLowerAGenuineVerdict() {
        // 30 days (2) + 5 checks (1) - other stores much cheaper (1) = 2
        ConfidenceFinding finding = confidence.assess(Verdict.GENUINE, 5, 30, rs("1000"),
                rs("20"), List.of(rs("700"), rs("750")));
        assertThat(finding.level()).isEqualTo(ConfidenceLevel.MEDIUM);
        assertThat(finding.signals()).anyMatch(text -> text.startsWith("Other stores disagree"));
    }

    @Test
    void aVeryLargeClaimLowersAGenuineVerdict() {
        // 30 days (2) + 5 checks (1) - 60% claimed (1) = 2
        ConfidenceFinding finding = confidence.assess(Verdict.GENUINE, 5, 30, rs("1000"), rs("60"), List.of());
        assertThat(finding.level()).isEqualTo(ConfidenceLevel.MEDIUM);
        assertThat(finding.signals()).anyMatch(text -> text.contains("Unusually large"));
    }

    @Test
    void inflatedVerdictAgreesWhenOtherStoresAreNotDearer() {
        assertThat(VerdictConfidence.agreesWithOtherStores(Verdict.INFLATED_ORIGINAL, rs("1000"), rs("900"))).isTrue();
        assertThat(VerdictConfidence.agreesWithOtherStores(Verdict.INFLATED_ORIGINAL, rs("800"), rs("900"))).isFalse();
        assertThat(VerdictConfidence.agreesWithOtherStores(Verdict.GENUINE, rs("1050"), rs("1000"))).isTrue();
        assertThat(VerdictConfidence.agreesWithOtherStores(Verdict.GENUINE, rs("1051"), rs("1000"))).isFalse();
    }
}

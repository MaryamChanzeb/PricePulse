package com.pricepulse.rules;

import com.pricepulse.TestRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The numbers a shopper sees when a sale arrives weeks after the product was first scrolled past. */
class SaleStoryTest {

    private final RuleConfig config = TestRules.defaults();

    @Test
    void normalPriceThenRaisedThenSale() {
        History h = new History().at(35, "5000").at(20, "5000").at(8, "6500").at(4, "6500");
        h.now("5200", "6500", true);

        SaleStory story = SaleStory.of(h.newestFirst(), config).orElseThrow();

        assertThat(story.earlierPrice()).isEqualByComparingTo("5000");
        assertThat(story.peakPrice()).isEqualByComparingTo("6500");
        assertThat(story.peakAt()).isEqualTo(History.NOW.minus(java.time.Duration.ofDays(8))); // when it was raised
        assertThat(story.salePrice()).isEqualByComparingTo("5200");
        assertThat(story.claimedPct()).isEqualByComparingTo("20.00");
        assertThat(story.realPct()).isEqualByComparingTo("-4.00");
        assertThat(story.summary()).isEqualTo("Rs 5,000 on 6 Nov, raised to Rs 6,500 by 18 Nov, now Rs 5,200 on sale. "
                + "The store claims 20% off; compared with the earlier price it is 4% more expensive.");
    }

    @Test
    void aRealDropHasNoPeak() {
        History h = new History().at(30, "5000").at(3, "5000");
        h.now("4000", "5000", true);

        SaleStory story = SaleStory.of(h.newestFirst(), config).orElseThrow();

        assertThat(story.peakPrice()).isNull();
        assertThat(story.realPct()).isEqualByComparingTo("20.00");
        assertThat(story.summary()).endsWith("compared with the earlier price it is 20% cheaper.");
    }

    @Test
    void theSamePriceWithANewWasPrice() {
        History h = new History().at(30, "3000").at(10, "3000").at(2, "3000", "5000", true);
        h.now("3000", "5000", true);

        SaleStory story = SaleStory.of(h.newestFirst(), config).orElseThrow();

        assertThat(story.earlierPrice()).isEqualByComparingTo("3000");
        assertThat(story.saleSince()).isEqualTo(History.NOW.minus(java.time.Duration.ofDays(2)));
        assertThat(story.summary()).contains("not cheaper at all");
    }

    @Test
    void nothingToTellWithoutASaleOrWithoutAnEarlierPrice() {
        History regular = new History().at(10, "3000");
        regular.now("2900", null, false);
        assertThat(SaleStory.of(regular.newestFirst(), config)).isEmpty();

        History alwaysOnSale = new History().at(5, "3000", "5000", true);
        alwaysOnSale.now("3000", "5000", true);
        assertThat(SaleStory.of(alwaysOnSale.newestFirst(), config)).isEmpty();
        assertThat(SaleStory.of(List.of(), config)).isEmpty();
    }

    @Test
    void theServerReadingTheSalePriceWithoutItsWasPriceKeepsTheStory() {
        History h = new History().at(30, "5000").at(2, "4000", "5000", true);
        List<PricePoint> history = new java.util.ArrayList<>(h.newestFirst());
        history.add(0, new PricePoint(new BigDecimal("4000"), null, false, History.NOW, false));

        assertThat(SaleStory.of(history, config).orElseThrow().claimedPrice()).isEqualByComparingTo("5000");
    }
}

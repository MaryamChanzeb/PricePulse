package com.pricepulse.service;

import com.pricepulse.TestUsers;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Shopper;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What the alert e-mail says, and that nothing is sent when e-mail is off. */
class AlertEmailServiceTest {

    private final PriceObservationRepository observations = mock(PriceObservationRepository.class);
    private final DiscountVerdictRepository verdicts = mock(DiscountVerdictRepository.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final Shopper sara = TestUsers.shopper(1L, "sara@mail.pk");
    private Product jacket;
    private AlertEmailService service;

    private PriceObservation price(String price, String claimed, int daysAgo) {
        return new PriceObservation(jacket, sara, new BigDecimal(price), claimed == null ? null : new BigDecimal(claimed),
                claimed != null, Instant.now().minus(Duration.ofDays(daysAgo)));
    }

    @BeforeEach
    void setUp() {
        jacket = new Product(new Store("Daraz", "daraz.pk", "PKR", true), "924", "Men's <Bomber> Jacket",
                "https://www.daraz.pk/products/j-i924.html", null);
        ReflectionTestUtils.setField(jacket, "id", 7L);
        service = new AlertEmailService(sender, observations, verdicts, com.pricepulse.TestRules.defaults(),
                "https://pricepulse.example/");
        when(observations.findByProductAndStatusOrderByObservedAtDesc(jacket, ObservationStatus.ACCEPTED))
                .thenReturn(List.of(price("9093", "12999", 0), price("9500", null, 10), price("8800", null, 20),
                        price("7000", null, 45))); // newest first; the 45-day-old price is outside the 30 days
    }

    @Test
    void emailHasProductStorePricesThirtyDayRangeVerdictAndLinks() {
        EmailMessage mail = service.compose(sara, jacket, "Inflated Discount - Men's <Bomber> Jacket",
                "More price history changed the verdict.", Verdict.INFLATED_ORIGINAL);

        assertThat(mail.to()).isEqualTo("sara@mail.pk");
        assertThat(mail.subject()).isEqualTo("Price Pulse: Inflated Discount - Men's <Bomber> Jacket");
        assertThat(mail.text()).contains("Product: Men's <Bomber> Jacket", "Store: Daraz", "Current price: Rs 9,093",
                "Claimed original price: Rs 12,999", "lowest Rs 8,800, highest Rs 9,500", "Verdict: Inflated Discount",
                "https://pricepulse.example/product.html?id=7", "https://pricepulse.example/dashboard.html#watchlist");
        assertThat(mail.html()).contains("Men&#39;s &lt;Bomber&gt; Jacket").doesNotContain("<Bomber>");
    }

    @Test
    void withoutAGivenVerdictTheLatestOneIsShown() {
        when(verdicts.findFirstByProductOrderByCreatedAtDesc(jacket)).thenReturn(java.util.Optional.empty());
        assertThat(service.compose(sara, jacket, "s", "Price alert", null).text()).contains("Verdict: Not enough data yet");
    }

    @Test
    void stillQueuedInLogModeSoTheServerLogShowsIt() {
        when(sender.isEnabled()).thenReturn(false);
        service.send(sara, jacket, "s", "text", Verdict.GENUINE);
        verify(sender).sendAsync(any(EmailMessage.class));
    }

    @Test
    void testEmailAtMostOnceAMinute() {
        when(sender.from()).thenReturn("pricepulse.pk@gmail.com");
        when(sender.send(any(EmailMessage.class))).thenReturn(true);
        assertThat(service.sendTest(1L, "sara@mail.pk")).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.sendTest(1L, "sara@mail.pk"))
                .isInstanceOf(com.pricepulse.exception.ValidationException.class);
        verify(sender).send(org.mockito.ArgumentMatchers.argThat(mail -> mail.to().equals("sara@mail.pk")
                && mail.text().contains("pricepulse.pk@gmail.com")));
    }

    @Test
    void queuedWhenEmailIsOn() {
        when(sender.isEnabled()).thenReturn(true);
        service.send(sara, jacket, "s", "text", Verdict.GENUINE);
        verify(sender).sendAsync(any(EmailMessage.class));
    }
}

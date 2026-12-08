package com.pricepulse.service;

import com.pricepulse.TestRules;
import com.pricepulse.TestUsers;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationSource;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Shopper;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.NotificationRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A sale on a product the shopper only scrolled past: told once, at most one digest a day. */
class SeenProductAlertServiceTest {

    private final Instant now = Instant.parse("2026-12-08T10:00:00Z");
    private final DiscountVerdictRepository verdicts = mock(DiscountVerdictRepository.class);
    private final PriceObservationRepository observations = mock(PriceObservationRepository.class);
    private final NotificationRepository stored = mock(NotificationRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final AlertEmailService emails = mock(AlertEmailService.class);
    private final SeenProductAlertService service = new SeenProductAlertService(verdicts, observations, stored, users,
            notifications, emails, TestRules.defaults(), true);
    private final Shopper sara = TestUsers.shopper(1L, "sara@mail.pk");
    private final List<DiscountVerdict> sales = new ArrayList<>();
    private final List<Object[]> seen = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(verdicts.findLatestSaleVerdictsSince(any())).thenReturn(sales);
        when(observations.lastSeenByNonWatchers(any(), any())).thenReturn(seen);
        when(users.findAllById(any())).thenAnswer(call ->
                ((Iterable<?>) call.getArgument(0)).iterator().hasNext() ? List.of(sara) : List.of());
    }

    /** Rs 5,000 when Sara scrolled past it; the tracker found it raised, then "on sale". */
    private Product saleFoundByTracker(long id, int seenDaysAgo) {
        Product shirt = new Product(new Store("shop.pk", "shop.pk", "PKR", true), "S" + id, "Shirt " + id,
                "https://shop.pk/products/" + id, null);
        ReflectionTestUtils.setField(shirt, "id", id);
        PriceObservation sale = PriceObservation.collected(shirt, ObservationSource.TRACKER, new BigDecimal("5200"),
                new BigDecimal("6500"), true, now.minus(Duration.ofHours(2)));
        PriceObservation raised = PriceObservation.collected(shirt, ObservationSource.TRACKER, new BigDecimal("6500"), null,
                false, now.minus(Duration.ofDays(6)));
        PriceObservation first = new PriceObservation(shirt, sara, new BigDecimal("5000"), null, false, now.minus(Duration.ofDays(30)));
        when(observations.findByProductAndStatusOrderByObservedAtDesc(shirt, ObservationStatus.ACCEPTED))
                .thenReturn(List.of(sale, raised, first));
        sales.add(new DiscountVerdict(shirt, sale, Verdict.PRICE_HIKE_BEFORE_SALE, BigDecimal.ZERO,
                BigDecimal.valueOf(20 + id), "raised before the sale"));
        seen.add(new Object[] {id, 1L, now.minus(Duration.ofDays(seenDaysAgo))});
        return shirt;
    }

    @Test
    void aShopperWhoNeverPressedWatchIsToldWithTheExactNumbers() {
        Product shirt = saleFoundByTracker(1, 30);

        assertThat(service.sendDigests(now)).isEqualTo(1);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifications).create(eq(sara), eq(shirt), message.capture());
        assertThat(message.getValue()).startsWith(SeenProductAlertService.MARK).contains("Verdict: Inflated Discount")
                .contains("Rs 5,000").contains("raised to Rs 6,500").contains("now Rs 5,200");
        verify(emails).sendDigest(eq(sara), any());
    }

    @Test
    void manyProductsGiveOneEmailWithTheFiveLargestClaims() {
        for (long id = 1; id <= 8; id++) {
            saleFoundByTracker(id, 30);
        }
        service.sendDigests(now);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AlertEmailService.DigestItem>> items = ArgumentCaptor.forClass(List.class);
        verify(emails, times(1)).sendDigest(eq(sara), items.capture());
        assertThat(items.getValue()).extracting(item -> item.product().getId()).containsExactly(8L, 7L, 6L, 5L, 4L);
    }

    @Test
    void nothingIsSentTwiceADayAboutAKnownOutcomeOrASaleTheShopperSaw() {
        saleFoundByTracker(1, 0); // Sara looked after the sale was found: she saw the verdict herself
        seen.set(0, new Object[] {1L, 1L, now.minus(Duration.ofHours(1))});
        assertThat(service.sendDigests(now)).isZero();

        seen.set(0, new Object[] {1L, 1L, now.minus(Duration.ofDays(30))});
        when(notifications.latestMessageContaining(eq(sara), any(), anyString())).thenReturn("... Verdict: Inflated Discount.");
        assertThat(service.sendDigests(now)).isZero();

        when(notifications.latestMessageContaining(eq(sara), any(), anyString())).thenReturn(null);
        when(stored.existsByUserAndMessageStartingWithAndCreatedAtAfter(eq(sara), contains("Sale on"), any())).thenReturn(true);
        assertThat(service.sendDigests(now)).isZero();
        verify(emails, never()).sendDigest(any(), any());
    }
}

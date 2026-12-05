package com.pricepulse.service;

import com.pricepulse.TestRules;
import com.pricepulse.TestUsers;
import com.pricepulse.dto.EarlyTrackingResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Shopper;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.rules.EarlyAssessment;
import com.pricepulse.rules.EarlyDiscountCheck;
import com.pricepulse.rules.VerdictConfidence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** Cold start: a NOT_ENOUGH_DATA verdict gets progress, an early LOW-confidence check and the cheapest other store. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductEarlyTrackingTest {

    @Mock private ProductRepository productRepository;
    @Mock private PriceObservationRepository observationRepository;
    @Mock private DiscountVerdictRepository verdictRepository;

    private ProductService service;
    private final Shopper sara = TestUsers.shopper(1L, "sara@mail.pk");
    private Product speaker;
    private Product speakerElsewhere;
    private final List<PriceObservation> speakerHistory = new ArrayList<>(); // newest first

    @BeforeEach
    void setUp() {
        service = new ProductService(productRepository, observationRepository, verdictRepository,
                new EarlyDiscountCheck(TestRules.defaults()), new VerdictConfidence(TestRules.defaults()), TestRules.defaults());
        speaker = product(1L, store(1L, "Sample Store", "localhost:8080"), "Bluetooth Speaker Mini");
        speakerElsewhere = product(2L, store(2L, "Sample Store 2", "127.0.0.1:8080"), "Bluetooth Speaker Mini");
        when(productRepository.findById(1L)).thenReturn(Optional.of(speaker));
        when(observationRepository.findByProductAndStatusOrderByObservedAtDesc(speaker, ObservationStatus.ACCEPTED))
                .thenReturn(speakerHistory);
        when(productRepository.findTop100ByTitleContainingIgnoreCase(anyString())).thenReturn(List.of());
    }

    private static Store store(long id, String name, String domain) {
        Store store = new Store(name, domain, "PKR", true);
        ReflectionTestUtils.setField(store, "id", id);
        return store;
    }

    private static Product product(long id, Store store, String title) {
        Product product = new Product(store, "sku" + id, title, "http://" + store.getDomain() + "/p" + id, null);
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private PriceObservation seen(Product product, String price, String claimed, int daysAgo) {
        return new PriceObservation(product, sara, new BigDecimal(price), claimed == null ? null : new BigDecimal(claimed),
                claimed != null, Instant.now().minus(Duration.ofDays(daysAgo)).minusSeconds(60));
    }

    private VerdictResponse notEnoughData() {
        PriceObservation latest = speakerHistory.get(0);
        return VerdictResponse.from(new DiscountVerdict(speaker, latest, Verdict.NOT_ENOUGH_DATA, null, null,
                "Not enough price history yet"));
    }

    @Test
    void firstVisitShowsOneOfThreeChecksOnDayOneAndJudgesTheClaim() {
        speakerHistory.add(seen(speaker, "2999", "7999", 0));

        EarlyTrackingResponse early = service.withEarlyTracking(notEnoughData(), speaker).earlyTracking();

        assertThat(early.confidence()).isEqualTo("LOW");
        assertThat(early.progress()).isEqualTo("1 of 3 checks • Day 1 of 7");
        assertThat(early.assessment()).isEqualTo(EarlyAssessment.LOOKS_SUSPICIOUS);
        assertThat(early.otherStoreCount()).isZero();
        assertThat(early.cheapestElsewhere()).isNull();
    }

    @Test
    void progressCountsChecksAndDaysButNeverPastTheTarget() {
        speakerHistory.add(seen(speaker, "3100", null, 0));
        speakerHistory.add(seen(speaker, "3100", null, 3));
        speakerHistory.add(seen(speaker, "3100", null, 4));
        speakerHistory.add(seen(speaker, "3100", null, 5));

        EarlyTrackingResponse early = service.withEarlyTracking(notEnoughData(), speaker).earlyTracking();

        assertThat(early.progress()).isEqualTo("3 of 3 checks • Day 6 of 7");
        assertThat(early.assessment()).isEqualTo(EarlyAssessment.NO_DISCOUNT_CLAIMED);
    }

    @Test
    void sameProductAtAnotherStoreIsShownAtOnce() {
        speakerHistory.add(seen(speaker, "2999", "7999", 0));
        when(productRepository.findTop100ByTitleContainingIgnoreCase(anyString())).thenReturn(List.of(speaker, speakerElsewhere));
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(eq(speakerElsewhere), eq(ObservationStatus.ACCEPTED)))
                .thenReturn(Optional.of(seen(speakerElsewhere, "3099", null, 1)));

        EarlyTrackingResponse early = service.withEarlyTracking(notEnoughData(), speaker).earlyTracking();

        assertThat(early.otherStoreCount()).isEqualTo(1);
        assertThat(early.cheapestElsewhere().storeName()).isEqualTo("Sample Store 2");
        assertThat(early.reason()).contains("Other stores sell this product for Rs 3,099 or less");
    }

    @Test
    void aRealVerdictIsNotChanged() {
        speakerHistory.add(seen(speaker, "2999", "7999", 0));
        VerdictResponse genuine = VerdictResponse.from(new DiscountVerdict(speaker, speakerHistory.get(0),
                Verdict.GENUINE, null, null, "ok"));
        assertThat(service.withEarlyTracking(genuine, speaker)).isSameAs(genuine);
    }

    @Test
    void productWithNoAcceptedPriceHasNoEarlyDetails() {
        VerdictResponse none = VerdictResponse.notAnalysedYet(1L);
        assertThat(service.withEarlyTracking(none, speaker).earlyTracking()).isNull();
    }
}

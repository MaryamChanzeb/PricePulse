package com.pricepulse.service;

import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.TestRules;
import com.pricepulse.TestTracker;
import com.pricepulse.TestUsers;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationSource;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.service.AutomaticObservationService.ArchivedPrice;
import com.pricepulse.service.AutomaticObservationService.Outcome;
import com.pricepulse.tracker.PageProduct;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Prices the server collects itself get the same checks as a shopper's price, and are marked with their source. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AutomaticObservationServiceTest {

    @Mock private StoreRepository storeRepository;
    @Mock private ProductRepository productRepository;
    @Mock private PriceObservationRepository observationRepository;
    @Mock private DiscountVerdictRepository verdictRepository;
    @Mock private DiscountAnalysisService discountAnalysisService;
    @Mock private WatchlistService watchlistService;

    private AutomaticObservationService service;
    private Store shop;
    private Product lamp;
    private final Instant now = Instant.parse("2026-12-03T10:00:00Z");

    @BeforeEach
    void setUp() {
        service = new AutomaticObservationService(storeRepository, productRepository, observationRepository,
                verdictRepository, discountAnalysisService, watchlistService, TestRules.defaults(), TestTracker.defaults());
        shop = new Store("lamps.pk", "lamps.pk", "PKR", true);
        ReflectionTestUtils.setField(shop, "id", 3L);
        lamp = new Product(shop, "L-1", "Desk Lamp", "https://lamps.pk/products/desk-lamp", null);
        ReflectionTestUtils.setField(lamp, "id", 7L);
        when(productRepository.findById(7L)).thenReturn(Optional.of(lamp));
        when(storeRepository.findById(3L)).thenReturn(Optional.of(shop));
        when(observationRepository.save(any(PriceObservation.class))).thenAnswer(call -> call.getArgument(0));
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(any(), eq(ObservationStatus.ACCEPTED)))
                .thenReturn(Optional.empty());
        when(verdictRepository.findFirstByProductOrderByCreatedAtDesc(any())).thenReturn(Optional.empty());
        when(discountAnalysisService.analyse(any(PriceObservation.class))).thenAnswer(call -> {
            PriceObservation observation = call.getArgument(0);
            return new DiscountVerdict(observation.getProduct(), observation, Verdict.NOT_ENOUGH_DATA, null, null, "test");
        });
    }

    private static PageProduct page(String sku, String price) {
        return new PageProduct(sku, "Desk Lamp", null, new BigDecimal(price), null, false, "PKR");
    }

    private void lastAcceptedPriceIs(String price) {
        PriceObservation last = new PriceObservation(lamp, TestUsers.shopper(1L, "a@b.pk"), new BigDecimal(price), null,
                false, now.minus(Duration.ofDays(1)));
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(lamp, ObservationStatus.ACCEPTED))
                .thenReturn(Optional.of(last));
    }

    @Test
    void watchedProductsComeFirstAndShopsTakeTurnsWithACapPerShop() {
        Store other = new Store("bags.pk", "bags.pk", "PKR", true);
        ReflectionTestUtils.setField(other, "id", 4L);
        List<Product> all = new ArrayList<>();
        for (long id = 1; id <= 6; id++) {
            Product product = new Product(id == 6 ? other : shop, "S" + id, "P" + id, "https://x.pk/products/" + id, null);
            ReflectionTestUtils.setField(product, "id", id);
            all.add(product);
        }
        when(productRepository.findWatchedIdsToTrack(any(), any())).thenReturn(List.of(5L));
        when(productRepository.findSeenIdsToTrack(any(), any(), any())).thenReturn(List.of(1L, 2L, 3L, 4L, 6L));
        when(productRepository.findAllById(any())).thenReturn(all);

        assertThat(service.targetsToTrack(now, 100)).extracting(AutomaticObservationService.TrackTarget::productId)
                .containsExactly(5L, 6L, 1L, 2L); // at most 3 pages of one shop in these settings
        verify(productRepository).findSeenIdsToTrack(eq(now.minus(Duration.ofDays(60))), eq(now.minus(Duration.ofHours(20))), any());
    }

    @Test
    void aTrackedPriceIsSavedAsTrackerAnalysedAndChecksTheWatchAlerts() {
        lastAcceptedPriceIs("2000");

        Outcome outcome = service.recordTracked(7L, page("L-1", "1500"), now);

        assertThat(outcome).isEqualTo(Outcome.RECORDED);
        ArgumentCaptor<PriceObservation> saved = ArgumentCaptor.forClass(PriceObservation.class);
        verify(observationRepository).save(saved.capture());
        assertThat(saved.getValue().getSource()).isEqualTo(ObservationSource.TRACKER);
        assertThat(saved.getValue().getUser()).isNull();
        verify(discountAnalysisService).analyse(saved.getValue());
        verify(watchlistService).checkAlerts(eq(lamp), eq(new BigDecimal("2000")), eq(new BigDecimal("1500")));
        assertThat(lamp.getLastTrackedAt()).isEqualTo(now);
    }

    @Test
    void aTrackedPriceThatJumpsTooMuchIsHeldForTheAdminLikeAShoppersPrice() {
        lastAcceptedPriceIs("2000");

        assertThat(service.recordTracked(7L, page("L-1", "500"), now)).isEqualTo(Outcome.FLAGGED); // -75%
        verify(discountAnalysisService, never()).analyse(any());
        verify(watchlistService, never()).checkAlerts(any(), any(), any());
    }

    @Test
    void anotherProductAtTheSameAddressOrARecentTrackedPriceIsNotSaved() {
        assertThat(service.recordTracked(7L, page("OTHER", "1500"), now)).isEqualTo(Outcome.OTHER_PRODUCT);

        when(observationRepository.existsByProductAndSourceAndObservedAtAfter(eq(lamp), eq(ObservationSource.TRACKER), any()))
                .thenReturn(true);
        assertThat(service.recordTracked(7L, page("L-1", "1500"), now)).isEqualTo(Outcome.ALREADY_RECENT);
        verify(observationRepository, never()).save(any());
    }

    @Test
    void theArchiveIsAskedOnlyOnceAndOnlyWhileTheHistoryIsShort() {
        assertThat(service.claimArchiveLookup(7L, false, now)).isPresent();
        assertThat(lamp.isArchiveChecked()).isTrue();
        assertThat(service.claimArchiveLookup(7L, false, now)).isEmpty(); // already asked
        assertThat(service.claimArchiveLookup(7L, true, now)).isPresent(); // the admin may ask again

        Product busy = new Product(shop, "B-1", "Busy", "https://lamps.pk/products/b", null);
        ReflectionTestUtils.setField(busy, "id", 8L);
        when(productRepository.findById(8L)).thenReturn(Optional.of(busy));
        when(observationRepository.countByProductAndStatus(busy, ObservationStatus.ACCEPTED)).thenReturn(3L);
        assertThat(service.claimArchiveLookup(8L, false, now)).isEmpty(); // enough prices already
    }

    @Test
    void archivedPricesKeepTheirOwnDatesAndTheVerdictIsWorkedOutAgain() {
        lastAcceptedPriceIs("1500");
        Instant fortyDaysAgo = now.minus(Duration.ofDays(40));
        Instant twentyDaysAgo = now.minus(Duration.ofDays(20));
        when(observationRepository.existsByProductAndObservedAt(lamp, twentyDaysAgo)).thenReturn(true); // already there
        DiscountVerdict genuine = new DiscountVerdict(lamp,
                PriceObservation.collected(lamp, ObservationSource.TRACKER, new BigDecimal("1500"), null, false, now),
                Verdict.GENUINE, null, null, "test");
        when(discountAnalysisService.reanalyseLatest(lamp)).thenReturn(Optional.of(genuine));

        int added = service.recordArchived(7L, List.of(
                new ArchivedPrice(fortyDaysAgo, page("L-1", "1600")),
                new ArchivedPrice(twentyDaysAgo, page("L-1", "1550")),
                new ArchivedPrice(now.plus(Duration.ofDays(1)), page("L-1", "1500")),  // in the future: skipped
                new ArchivedPrice(fortyDaysAgo.minusSeconds(60), page("X-9", "1500"))), // another product: skipped
                now);

        assertThat(added).isEqualTo(1);
        ArgumentCaptor<PriceObservation> saved = ArgumentCaptor.forClass(PriceObservation.class);
        verify(observationRepository, times(1)).save(saved.capture());
        assertThat(saved.getValue().getSource()).isEqualTo(ObservationSource.ARCHIVE);
        assertThat(saved.getValue().getObservedAt()).isEqualTo(fortyDaysAgo);
        verify(discountAnalysisService).reanalyseLatest(lamp);
        verify(watchlistService).notifyHistoryReady(lamp, Verdict.GENUINE); // first real verdict: watchers are told
    }

    @Test
    void reanalyseWorksOutTheVerdictAgainAndTellsWatchersOnlyAboutTheFirstRealOne() {
        DiscountVerdict inflated = new DiscountVerdict(lamp,
                PriceObservation.collected(lamp, ObservationSource.TRACKER, new BigDecimal("1500"), null, false, now),
                Verdict.INFLATED_ORIGINAL, null, null, "test");
        when(discountAnalysisService.reanalyseLatest(lamp)).thenReturn(Optional.of(inflated));

        assertThat(service.reanalyse(7L)).get().extracting(VerdictResponse::verdict).isEqualTo(Verdict.INFLATED_ORIGINAL);
        verify(watchlistService).notifyHistoryReady(lamp, Verdict.INFLATED_ORIGINAL); // was still "not enough data"

        when(verdictRepository.findFirstByProductOrderByCreatedAtDesc(lamp)).thenReturn(Optional.of(inflated));
        service.reanalyse(7L);
        verify(watchlistService, times(1)).notifyHistoryReady(any(), any()); // already had a real verdict: no second one

        when(discountAnalysisService.reanalyseLatest(lamp)).thenReturn(Optional.empty());
        assertThat(service.reanalyse(7L)).isEmpty(); // no accepted price yet
    }

    @Test
    void aDiscoveredProductIsCreatedForItsShopAndItsPriceRecorded() {
        when(productRepository.findByStoreAndStoreSku(shop, "N-5")).thenReturn(Optional.empty());
        when(productRepository.save(any(Product.class))).thenAnswer(call -> call.getArgument(0));

        Outcome outcome = service.recordDiscovered(3L, "https://lamps.pk/products/floor-lamp", page("N-5", "3000"), now);

        assertThat(outcome).isEqualTo(Outcome.RECORDED);
        ArgumentCaptor<Product> created = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(created.capture());
        assertThat(created.getValue().getStore()).isSameAs(shop);
        assertThat(created.getValue().getUrl()).isEqualTo("https://lamps.pk/products/floor-lamp");
    }

    @Test
    void aProductFirstSeenOnACardTakesTheRealSkuItsPageShows() {
        Product fromCard = new Product(shop, "page:/products/desk-lamp", "Desk Lamp", "https://lamps.pk/products/desk-lamp", null);
        ReflectionTestUtils.setField(fromCard, "id", 8L);
        when(productRepository.findById(8L)).thenReturn(Optional.of(fromCard));
        when(productRepository.findByStoreAndStoreSku(shop, "L-1")).thenReturn(Optional.of(lamp));
        assertThat(service.recordTracked(8L, page("L-1", "1500"), now)).isEqualTo(Outcome.OTHER_PRODUCT); // SKU taken

        when(productRepository.findByStoreAndStoreSku(shop, "L-2")).thenReturn(Optional.empty());
        assertThat(service.recordTracked(8L, page("L-2", "1500"), now)).isEqualTo(Outcome.RECORDED);
        assertThat(fromCard.getStoreSku()).isEqualTo("L-2");
    }
}

package com.pricepulse.service;

import com.pricepulse.TestRules;
import com.pricepulse.TestUsers;
import com.pricepulse.dto.ObservationRequest;
import com.pricepulse.dto.ObservationResponse;
import com.pricepulse.exception.PriceValidationException;
import com.pricepulse.exception.UnsupportedStoreException;
import com.pricepulse.exception.ValidationException;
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
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * FR-10 to FR-14, FR-23, FR-28. These are the SAME test cases that tested the first version inside
 * ObservationController (before the Z8 refactoring). Only "controller.submit(caller, ...)" became
 * "service.record(1L, ...)": the behaviour is unchanged, which is what a refactoring must guarantee.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ObservationServiceTest {

    private static final String DARAZ_URL = "https://www.daraz.pk/products/smart-watch-x2-i123.html";

    @Mock private UserRepository userRepository;
    @Mock private StoreRepository storeRepository;
    @Mock private ProductRepository productRepository;
    @Mock private PriceObservationRepository observationRepository;
    @Mock private DiscountVerdictRepository verdictRepository;
    @Mock private DiscountAnalysisService discountAnalysisService;
    @Mock private WatchlistService watchlistService;
    @Mock private ProductService productService;
    @Mock private ApplicationEventPublisher events;

    private ObservationService service;
    private Shopper sara;
    private Store daraz;
    private Product watch;

    @BeforeEach
    void setUp() {
        service = new ObservationService(userRepository, storeRepository, productRepository,
                observationRepository, verdictRepository, discountAnalysisService, watchlistService, productService,
                TestRules.defaults(), events);
        // the cold-start details are tested in ProductEarlyTrackingTest; here the verdict passes through unchanged
        when(productService.withDetails(any(), any())).thenAnswer(call -> call.getArgument(0));
        sara = TestUsers.shopper(1L, "sara@mail.pk");
        daraz = new Store("Daraz", "daraz.pk", "PKR", true);
        watch = new Product(daraz, "123", "Smart Watch X2", DARAZ_URL, null);

        when(userRepository.findById(1L)).thenReturn(Optional.of(sara));
        when(storeRepository.findByDomain("daraz.pk")).thenReturn(Optional.of(daraz));
        when(productRepository.findByStoreAndStoreSku(daraz, "123")).thenReturn(Optional.of(watch));
        when(observationRepository.findFirstByProductAndUserAndObservedAtAfterOrderByObservedAtDesc(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(any(), eq(ObservationStatus.ACCEPTED)))
                .thenReturn(Optional.empty());
        when(observationRepository.save(any(PriceObservation.class))).thenAnswer(call -> call.getArgument(0));
        when(verdictRepository.findFirstByProductOrderByCreatedAtDesc(any())).thenReturn(Optional.empty());
        when(discountAnalysisService.analyse(any(PriceObservation.class))).thenAnswer(call -> {
            PriceObservation observation = call.getArgument(0);
            return new DiscountVerdict(observation.getProduct(), observation, Verdict.GENUINE, null, null, "test");
        });
    }

    private ObservationRequest request(String price, String claimed) {
        return new ObservationRequest(DARAZ_URL, "123", "Smart Watch X2", null, price, claimed, true, "PKR");
    }

    private void lastAcceptedPriceIs(String price) {
        PriceObservation last = new PriceObservation(watch, sara, new BigDecimal(price), null, false,
                Instant.now().minusSeconds(86400));
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(watch, ObservationStatus.ACCEPTED))
                .thenReturn(Optional.of(last));
    }

    @Test
    void acceptedPriceIsAnalysedButFlaggedPriceIsNot() {
        ObservationResponse accepted = service.record(1L, request("5999", null));
        assertThat(accepted.verdict().verdict()).isEqualTo(Verdict.GENUINE);

        lastAcceptedPriceIs("5999");
        ObservationResponse flagged = service.record(1L, request("599", null));
        assertThat(flagged.verdict().verdict()).isEqualTo(Verdict.NOT_ENOUGH_DATA); // no earlier verdict exists
        verify(discountAnalysisService, times(1)).analyse(any());
    }

    @Test
    void alertsAreCheckedWithThePreviousPriceOnlyForAcceptedPrices() {
        lastAcceptedPriceIs("6000");
        service.record(1L, request("5000", null));               // -16.7%: accepted
        verify(watchlistService).checkAlerts(eq(watch), argThat(p -> p.compareTo(new BigDecimal("6000")) == 0),
                argThat(p -> p.compareTo(new BigDecimal("5000")) == 0));

        service.record(1L, request("100", null));                // -98%: flagged, no alerts
        verify(watchlistService, times(1)).checkAlerts(any(), any(), any());
    }

    @Test
    void watchersAreToldOnceWhenTheFirstRealVerdictArrives() {
        service.record(1L, request("5999", null)); // no verdict before -> GENUINE now: history is ready
        verify(watchlistService).notifyHistoryReady(watch, Verdict.GENUINE);

        DiscountVerdict earlier = new DiscountVerdict(watch,
                new PriceObservation(watch, sara, new BigDecimal("5999"), null, false, Instant.now()),
                Verdict.GENUINE, null, null, "test");
        when(verdictRepository.findFirstByProductOrderByCreatedAtDesc(watch)).thenReturn(Optional.of(earlier));
        lastAcceptedPriceIs("5999");
        service.record(1L, request("5899", null)); // GENUINE -> GENUINE: no second "history ready" message
        verify(watchlistService, times(1)).notifyHistoryReady(any(), any());
    }

    @Test
    void responseVerdictGetsEarlyTrackingAndConfidence() {
        service.record(1L, request("5999", null));
        verify(productService).withDetails(any(), eq(watch));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "abc", "NaN", "10000000.01", ""})
    void invalidPricesAreRejected(String price) {
        assertThatThrownBy(() -> service.record(1L, request(price, null)))
                .isInstanceOf(PriceValidationException.class)
                .hasMessage("Invalid price");
        verify(observationRepository, never()).save(any());
    }

    @Test
    void maximumPriceItselfIsAccepted() {
        ObservationResponse response = service.record(1L, request("10000000", null));
        assertThat(response.status()).isEqualTo(ObservationStatus.ACCEPTED);
    }

    @Test
    void storeDisabledByTheAdminIsRejected() {
        daraz.disable();
        assertThatThrownBy(() -> service.record(1L, request("5999", null)))
                .isInstanceOf(UnsupportedStoreException.class)
                .hasMessage("This store is not supported");
        verify(observationRepository, never()).save(any());
    }

    @Test
    void shopSeenForTheFirstTimeIsAddedAsSupportedStore() {
        when(storeRepository.findByDomain("outfitters.com.pk")).thenReturn(Optional.empty());
        when(storeRepository.save(any(Store.class))).thenAnswer(call -> call.getArgument(0));
        when(productRepository.save(any(Product.class))).thenAnswer(call -> call.getArgument(0));
        ObservationRequest brandPage = new ObservationRequest("https://www.outfitters.com.pk/products/shirt", "F0123",
                "Cotton Shirt", null, "2990", null, false, "usd");

        assertThat(service.record(1L, brandPage).status()).isEqualTo(ObservationStatus.ACCEPTED);

        ArgumentCaptor<Store> created = ArgumentCaptor.forClass(Store.class);
        verify(storeRepository).save(created.capture());
        assertThat(created.getValue().getDomain()).isEqualTo("outfitters.com.pk");
        assertThat(created.getValue().isSupported()).isTrue();
        assertThat(created.getValue().getCurrency()).isEqualTo("USD"); // the currency the page showed
        assertThat(ObservationService.currencyOrDefault(null)).isEqualTo("PKR");
        assertThat(ObservationService.currencyOrDefault("Rs.")).isEqualTo("PKR");
    }

    @Test
    void missingSkuIsRejected() {
        ObservationRequest noSku = new ObservationRequest(DARAZ_URL, " ", "Smart Watch X2", null, "5999", null, false, "PKR");
        assertThatThrownBy(() -> service.record(1L, noSku))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Product SKU is required");
    }

    @Test
    void newSkuCreatesTheProduct() {
        when(productRepository.findByStoreAndStoreSku(daraz, "999")).thenReturn(Optional.empty());
        when(productRepository.save(any(Product.class))).thenAnswer(call -> call.getArgument(0));
        ObservationRequest newProduct = new ObservationRequest(DARAZ_URL, "999", "New Item", null, "1500", null, false, "PKR");

        service.record(1L, newProduct);

        ArgumentCaptor<Product> created = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(created.capture());
        assertThat(created.getValue().getStoreSku()).isEqualTo("999");
        assertThat(created.getValue().getStore()).isSameAs(daraz);
    }

    @Test
    void secondObservationWithinSixHoursIsIgnored() {
        PriceObservation earlier = new PriceObservation(watch, sara, new BigDecimal("5999"), null, true,
                Instant.now().minusSeconds(3600));
        when(observationRepository.findFirstByProductAndUserAndObservedAtAfterOrderByObservedAtDesc(eq(watch), eq(sara), any()))
                .thenReturn(Optional.of(earlier));

        ObservationResponse response = service.record(1L, request("5999", "9999"));

        assertThat(response.duplicate()).isTrue();
        verify(observationRepository, never()).save(any());
    }

    @Test
    void changeOfMoreThanSixtyPercentIsFlagged() {
        lastAcceptedPriceIs("5999");
        ObservationResponse response = service.record(1L, request("599", null)); // -90%
        assertThat(response.status()).isEqualTo(ObservationStatus.FLAGGED);
    }

    @Test
    void changeOfExactlySixtyPercentIsStillAccepted() {
        lastAcceptedPriceIs("1000");
        assertThat(service.record(1L, request("1600", null)).status()).isEqualTo(ObservationStatus.ACCEPTED);
        assertThat(service.record(1L, request("400", null)).status()).isEqualTo(ObservationStatus.ACCEPTED);
        assertThat(service.record(1L, request("1600.01", null)).status()).isEqualTo(ObservationStatus.FLAGGED);
    }

    @Test
    void claimedPriceNotAboveThePriceIsIgnored() {
        service.record(1L, request("5999", "5000"));

        ArgumentCaptor<PriceObservation> saved = ArgumentCaptor.forClass(PriceObservation.class);
        verify(observationRepository).save(saved.capture());
        assertThat(saved.getValue().getClaimedOriginalPrice()).isNull();
    }

    @Test
    void firstObservationOfAProductIsAccepted() {
        ObservationResponse response = service.record(1L, request("5999", "9999"));
        assertThat(response.status()).isEqualTo(ObservationStatus.ACCEPTED);
        assertThat(response.duplicate()).isFalse();
    }

    @Test
    void flaggedPriceCannotRenameTheProductButAnAcceptedOneCan() {
        // Bug B5: a suspicious request used to change the title for everybody
        lastAcceptedPriceIs("5999");
        service.record(1L, new ObservationRequest(DARAZ_URL, "123", "Renamed by an attacker", null, "1", null, false, "PKR"));
        assertThat(watch.getTitle()).isEqualTo("Smart Watch X2");

        service.record(1L, new ObservationRequest(DARAZ_URL, "123", "Smart Watch X2 (2026 model)", null, "5899", null, false, "PKR"));
        assertThat(watch.getTitle()).isEqualTo("Smart Watch X2 (2026 model)");
    }

    // New small tests that were impossible before: the helper rules can now be tested on their own.

    @Test
    void outlierRuleOnItsOwn() {
        assertThat(service.isOutlier(null, new BigDecimal("1"))).isFalse();
        assertThat(service.isOutlier(new BigDecimal("1000"), new BigDecimal("1600"))).isFalse();
        assertThat(service.isOutlier(new BigDecimal("1000"), new BigDecimal("1600.01"))).isTrue();
    }

    @Test
    void domainOfAPageAddress() {
        assertThat(ObservationService.domainOf("https://www.daraz.pk/products/x.html?scm=1")).isEqualTo("daraz.pk");
        assertThat(ObservationService.domainOf("http://localhost:8080/sample-store/a.html")).isEqualTo("localhost:8080");
        assertThatThrownBy(() -> ObservationService.domainOf("javascript:alert(1)")).isInstanceOf(ValidationException.class);
    }

    @Test
    void aProductWithTooLittleHistoryAsksForOlderPricesAfterTheAnswerIsSaved() {
        when(observationRepository.countByProductAndStatus(watch, ObservationStatus.ACCEPTED)).thenReturn(1L);

        service.record(1L, request("5999", null));

        verify(events).publishEvent(argThat((Object event) -> event instanceof TrackerEvents.HistoryNeeded));
    }

    @Test
    void aProductAlreadyLookedUpOrWithEnoughHistoryDoesNotAskAgain() {
        when(observationRepository.countByProductAndStatus(watch, ObservationStatus.ACCEPTED)).thenReturn(3L);
        service.record(1L, request("5999", null));

        when(observationRepository.countByProductAndStatus(watch, ObservationStatus.ACCEPTED)).thenReturn(1L);
        watch.markArchiveChecked(Instant.now());
        service.record(1L, request("5999", null));

        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void aShopSeenForTheFirstTimeIsAddedAndAnnouncedForDiscovery() {
        when(storeRepository.findByDomain("lamps.pk")).thenReturn(Optional.empty());
        when(storeRepository.save(any(Store.class))).thenAnswer(call -> call.getArgument(0));
        when(productRepository.findByStoreAndStoreSku(any(), eq("L-1"))).thenAnswer(call ->
                Optional.of(new Product(call.getArgument(0), "L-1", "Lamp", "https://lamps.pk/products/lamp", null)));

        service.record(1L, new ObservationRequest("https://lamps.pk/products/lamp", "L-1", "Lamp", null, "1500", null,
                false, "PKR"));

        verify(events).publishEvent(argThat((Object event) -> event instanceof TrackerEvents.StoreAdded added
                && added.firstPageUrl().equals("https://lamps.pk/products/lamp")));
    }

    // ---------- passive tracking from product cards ----------

    private static final String CARD_URL = "https://www.daraz.pk/products/desk-fan";

    private ObservationRequest card(String sku) {
        return new ObservationRequest(CARD_URL, sku, "Desk Fan", null, "5490", null, false, "PKR");
    }

    @Test
    void aCardWithoutSkuCreatesAPlaceholderProductWithoutArchiveLookupOrDetails() {
        when(productRepository.findByStoreAndStoreSku(eq(daraz), any())).thenReturn(Optional.empty());
        when(productRepository.findFirstByStoreAndUrlOrderByIdAsc(daraz, CARD_URL)).thenReturn(Optional.empty());
        when(productRepository.save(any(Product.class))).thenAnswer(call -> call.getArgument(0));
        when(observationRepository.countByProductAndStatus(any(), eq(ObservationStatus.ACCEPTED))).thenReturn(0L);

        ObservationResponse saved = service.record(1L, card("page:/products/desk-fan"), ObservationService.Origin.CARD);

        assertThat(saved.status()).isEqualTo(ObservationStatus.ACCEPTED);
        ArgumentCaptor<Product> created = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(created.capture());
        assertThat(created.getValue().getStoreSku()).isEqualTo("page:/products/desk-fan");
        assertThat(created.getValue().hasPlaceholderSku()).isTrue();
        verify(events, never()).publishEvent(any(Object.class)); // no Internet Archive lookup for 40 cards at once
        verify(productService, never()).withDetails(any(), any());
    }

    @Test
    void aCardOfAProductKnownFromItsOwnPageUsesThatProduct() {
        Product fan = new Product(daraz, "FAN-9", "Desk Fan", CARD_URL, null);
        when(productRepository.findByStoreAndStoreSku(daraz, "page:/products/desk-fan")).thenReturn(Optional.empty());
        when(productRepository.findFirstByStoreAndUrlOrderByIdAsc(daraz, CARD_URL)).thenReturn(Optional.of(fan));

        service.record(1L, card("page:/products/desk-fan"), ObservationService.Origin.CARD);

        verify(productRepository, never()).save(any(Product.class));
        verify(observationRepository).save(argThat((PriceObservation saved) -> saved.getProduct() == fan));
        assertThat(fan.getStoreSku()).isEqualTo("FAN-9");
    }

    @Test
    void theProductPageGivesAProductFirstSeenOnACardItsRealSku() {
        Product fromCard = new Product(daraz, "page:/products/desk-fan", "Desk Fan", CARD_URL, null);
        when(productRepository.findByStoreAndStoreSku(daraz, "FAN-9")).thenReturn(Optional.empty());
        when(productRepository.findByStoreAndStoreSku(daraz, "page:/products/desk-fan")).thenReturn(Optional.of(fromCard));

        service.record(1L, new ObservationRequest(CARD_URL, "FAN-9", "Desk Fan", null, "5490", null, false, "PKR"));

        assertThat(fromCard.getStoreSku()).isEqualTo("FAN-9");
        verify(productRepository, never()).save(any(Product.class)); // one product, not two
    }

    @Test
    void placeholderSkuOfAPageAddress() {
        assertThat(ObservationService.placeholderSku("https://shop.pk/products/blue-shirt/")).isEqualTo("page:/products/blue-shirt");
        assertThat(ObservationService.placeholderSku("https://shop.pk/collections/men/products/blue-shirt"))
                .isEqualTo("page:/products/blue-shirt");
        assertThatThrownBy(() -> ObservationService.placeholderSku("https://shop.pk/")).isInstanceOf(ValidationException.class);
    }
}

package com.pricepulse.service;

import com.pricepulse.TestRules;
import com.pricepulse.TestTracker;
import com.pricepulse.TestUsers;
import com.pricepulse.dto.SampleProductResponse;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.model.WatchItem;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.NotificationRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.WatchItemRepository;
import com.pricepulse.rules.InflatedOriginalPriceRule;
import com.pricepulse.rules.PerpetualSaleRule;
import com.pricepulse.rules.PreSaleHikeRule;
import com.pricepulse.rules.RuleConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The Sample Store played from regular prices to a sale, through the REAL recording service and the real rules; only
 * the database is replaced by lists.
 */
class SampleStoreServiceTest {

    private final Instant now = Instant.parse("2026-12-12T09:00:00Z");
    private final RuleConfig rules = TestRules.defaults();
    private final StoreRepository stores = mock(StoreRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final PriceObservationRepository observations = mock(PriceObservationRepository.class);
    private final DiscountVerdictRepository verdicts = mock(DiscountVerdictRepository.class);
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final WatchItemRepository watches = mock(WatchItemRepository.class);
    private final WatchlistService watchlist = mock(WatchlistService.class);

    private Store store;
    private final Map<String, Product> bySku = new HashMap<>();
    private final List<PriceObservation> prices = new ArrayList<>();
    private final List<DiscountVerdict> given = new ArrayList<>();
    private SampleStoreService service;

    @BeforeEach
    void setUp() {
        when(stores.findByDomain(Store.SAMPLE_DOMAIN)).thenAnswer(call -> Optional.ofNullable(store));
        when(stores.save(any(Store.class))).thenAnswer(call -> {
            store = call.getArgument(0);
            ReflectionTestUtils.setField(store, "id", 9L);
            return store;
        });
        when(products.findByStoreAndStoreSku(any(), anyString())).thenAnswer(call -> Optional.ofNullable(bySku.get(call.<String>getArgument(1))));
        when(products.save(any(Product.class))).thenAnswer(call -> {
            Product product = call.getArgument(0);
            ReflectionTestUtils.setField(product, "id", bySku.size() + 1L);
            bySku.put(product.getStoreSku(), product);
            return product;
        });
        when(observations.save(any(PriceObservation.class))).thenAnswer(call -> {
            prices.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(observations.saveAll(anyList())).thenAnswer(call -> {
            prices.addAll(call.getArgument(0));
            return call.getArgument(0);
        });
        when(observations.findByProductAndStatusOrderByObservedAtDesc(any(), eq(ObservationStatus.ACCEPTED)))
                .thenAnswer(call -> newestFirst(call.getArgument(0)).toList());
        when(observations.findFirstByProductAndStatusOrderByObservedAtDesc(any(), eq(ObservationStatus.ACCEPTED)))
                .thenAnswer(call -> newestFirst(call.getArgument(0)).findFirst());
        when(observations.findFirstByProductAndUserIsNullAndStatusOrderByObservedAtDesc(any(), eq(ObservationStatus.ACCEPTED)))
                .thenAnswer(call -> newestFirst(call.getArgument(0)).filter(each -> each.getUser() == null).findFirst());
        doAnswer(call -> prices.removeIf(each -> true)).when(observations).deleteOfStore(9L);
        when(verdicts.save(any(DiscountVerdict.class))).thenAnswer(call -> {
            given.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(verdicts.findFirstByProductOrderByCreatedAtDesc(any())).thenAnswer(call ->
                given.stream().filter(each -> each.getProduct() == call.getArgument(0)).reduce((first, second) -> second));

        DiscountAnalysisService analysis = new DiscountAnalysisService(List.of(new InflatedOriginalPriceRule(rules),
                new PreSaleHikeRule(rules), new PerpetualSaleRule(rules)), rules, observations, verdicts);
        AutomaticObservationService recording = new AutomaticObservationService(stores, products, observations, verdicts,
                analysis, watchlist, rules, TestTracker.defaults());
        service = new SampleStoreService(stores, products, observations, verdicts, notifications, watches, analysis,
                recording, rules, "http://localhost:8080/");
        service.seedMissing(now);
    }

    private Stream<PriceObservation> newestFirst(Product product) {
        return prices.stream().filter(each -> each.getProduct() == product)
                .sorted(Comparator.comparing(PriceObservation::getObservedAt).reversed());
    }

    private SampleProductResponse loafers() {
        return service.load().get(0);
    }

    @Test
    void everyProductStartsWithThreeWeeksOfRegularPricesAndARestartAddsNothing() {
        assertThat(service.load()).hasSize(8).allMatch(product -> product.stage().equals(SampleStoreService.REGULAR)
                && product.saleStory() == null && product.price().compareTo(product.regularPrice()) == 0);
        assertThat(prices).hasSize(8 * SampleStoreService.HISTORY_DAYS.length);
        assertThat(service.seedMissing(now.plus(Duration.ofDays(3)))).isZero();
        assertThat(prices).hasSize(8 * SampleStoreService.HISTORY_DAYS.length);
    }

    @Test
    void raisedThenOnSaleIsInflatedWithTheThreePrices() {
        service.raise("leather-loafers", null, now);
        assertThat(loafers().stage()).isEqualTo(SampleStoreService.RAISED);
        assertThat(loafers().price()).isEqualByComparingTo("8900");

        service.startSale("leather-loafers", false, null, false, now.plusSeconds(60));

        SampleProductResponse sale = loafers();
        assertThat(sale.verdict()).isEqualTo(Verdict.PRICE_HIKE_BEFORE_SALE);
        assertThat(sale.saleStory().earlierPrice()).isEqualByComparingTo("6500");
        assertThat(sale.saleStory().peakPrice()).isEqualByComparingTo("8900");
        assertThat(sale.saleStory().salePrice()).isEqualByComparingTo("6800");
        assertThat(sale.wasPrice()).isEqualByComparingTo("8900");
        assertThat(service.load().get(1).stage()).isEqualTo(SampleStoreService.REGULAR); // only the chosen product
    }

    @Test
    void oneClickForTheWholeStoreGivesInflatedForEveryProduct() {
        service.startSale(null, false, null, true, now);
        assertThat(service.load()).allMatch(product -> product.verdict() == Verdict.PRICE_HIKE_BEFORE_SALE
                && product.saleStory().peakPrice() != null);
    }

    @Test
    void aGenuineMarkdownIsGenuineForEveryProductAlsoAfterARise() {
        service.raise("linen-shirt", null, now.minusSeconds(60));
        service.startSale(null, true, null, false, now);
        assertThat(service.load()).allMatch(product -> product.verdict() == Verdict.GENUINE
                && product.saleStory().realPct().signum() > 0);
    }

    @Test
    void aFakeWasPriceWithoutARiseIsInflatedEvenAtTheRegularPrice() {
        service.startSale("leather-loafers", false, new BigDecimal("6500"), false, now);
        assertThat(loafers().verdict()).isEqualTo(Verdict.INFLATED_ORIGINAL);
        assertThat(loafers().saleStory().realPct()).isEqualByComparingTo("0");
    }

    @Test
    void wrongStepsAreRefusedWithAReason() {
        assertThatThrownBy(() -> service.raise("leather-loafers", new BigDecimal("6000"), now))
                .isInstanceOf(ValidationException.class).hasMessageContaining("above Rs 6,500");
        assertThatThrownBy(() -> service.raise("leather-loafers", new BigDecimal("20000"), now))
                .hasMessageContaining("more than 60%");
        assertThatThrownBy(() -> service.raise(null, new BigDecimal("7000"), now)).hasMessageContaining("Choose one product");
        assertThatThrownBy(() -> service.raise("iphone", null, now)).hasMessageContaining("not in the Sample Store");
        service.startSale(null, false, null, true, now);
        assertThatThrownBy(() -> service.raise("leather-loafers", null, now)).hasMessageContaining("Reset the store");
        assertThatThrownBy(() -> service.startSale(null, true, null, false, now)).hasMessageContaining("Every product is already on sale");
    }

    @Test
    void aShoppersPriceNeverChangesWhatTheShopCharges() {
        prices.add(new PriceObservation(bySku.get("leather-loafers"), TestUsers.shopper(1L, "a@b.pk"), new BigDecimal("7000"),
                null, false, now));
        assertThat(loafers().price()).isEqualByComparingTo("6500");
    }

    @Test
    void resetGoesBackToTheStartAndTheSalePlaysAgain() {
        WatchItem watched = new WatchItem(TestUsers.shopper(1L, "a@b.pk"), bySku.get("leather-loafers"), new BigDecimal("6000"));
        watched.disarm();
        when(watches.findByProduct(bySku.get("leather-loafers"))).thenReturn(List.of(watched));
        service.startSale(null, false, null, true, now);

        service.reset(now.plusSeconds(600));

        verify(notifications).deleteOfStore(9L);
        verify(verdicts).deleteOfStore(9L);
        assertThat(service.load()).allMatch(product -> product.stage().equals(SampleStoreService.REGULAR));
        assertThat(watched.isAlertArmed()).isTrue();
        service.startSale(null, false, null, true, now.plusSeconds(900));
        assertThat(loafers().verdict()).isEqualTo(Verdict.PRICE_HIKE_BEFORE_SALE);
    }

    @Test
    void theShopIsItsOwnStoreWhereverTheServerRuns() {
        assertThat(ObservationService.domainOf("http://localhost:8080/sample-store/zaydan/linen-shirt.html")).isEqualTo(Store.SAMPLE_DOMAIN);
        assertThat(ObservationService.domainOf("https://pp.example/sample-store/zaydan/")).isEqualTo(Store.SAMPLE_DOMAIN);
        assertThat(ObservationService.domainOf("http://localhost:8080/sample-store/desk-lamp.html")).isEqualTo("localhost:8080");
    }
}

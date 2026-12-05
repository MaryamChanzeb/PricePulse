package com.pricepulse.service;

import com.pricepulse.TestUsers;
import com.pricepulse.dto.ProductSummaryResponse;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The dashboard's Compare tab: search by words or address, filter by store and verdict, sort by price. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductSearchTest {

    @Mock private ProductRepository productRepository;
    @Mock private PriceObservationRepository observationRepository;
    @Mock private DiscountVerdictRepository verdictRepository;
    @InjectMocks private ProductService service;

    private final Store daraz = store(1, "Daraz");
    private final Store sample = store(2, "Sample Store");
    private final List<PriceObservation> latest = new ArrayList<>();
    private final List<DiscountVerdict> verdicts = new ArrayList<>();
    private Product earbudsDaraz;
    private Product earbudsSample;
    private Product kettle;

    private static Store store(long id, String name) {
        Store store = new Store(name, name.toLowerCase().replace(' ', '-') + ".pk", "PKR", true);
        ReflectionTestUtils.setField(store, "id", id);
        return store;
    }

    private static Product product(long id, Store store, String title) {
        Product product = new Product(store, "sku" + id, title, "https://" + store.getDomain() + "/p" + id, null);
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private void price(Product product, String price, int hoursAgo) {
        latest.add(new PriceObservation(product, TestUsers.shopper(1L, "s@pp.pk"), new BigDecimal(price), null, false,
                Instant.now().minus(Duration.ofHours(hoursAgo))));
    }

    private void verdict(Product product, Verdict verdict) {
        PriceObservation observation = latest.stream().filter(each -> each.getProduct() == product).findFirst().orElseThrow();
        verdicts.add(new DiscountVerdict(product, observation, verdict, null, null, "test"));
    }

    @BeforeEach
    void setUp() {
        earbudsDaraz = product(10, daraz, "Wireless Earbuds Pro");
        earbudsSample = product(11, sample, "Wireless Earbuds Pro");
        kettle = product(12, sample, "Electric Kettle 1.7L");
        Product neverPriced = product(13, daraz, "Wireless Earbuds Lite");
        price(earbudsDaraz, "4999", 1);
        price(earbudsSample, "4499", 5);
        price(kettle, "2999", 2);
        verdict(earbudsDaraz, Verdict.INFLATED_ORIGINAL);
        verdict(earbudsSample, Verdict.GENUINE);
        when(productRepository.findTop100ByTitleContainingIgnoreCase("earbuds"))
                .thenReturn(List.of(earbudsDaraz, earbudsSample, neverPriced));
        when(productRepository.findTop200ByOrderByIdDesc()).thenReturn(List.of(kettle, earbudsSample, earbudsDaraz));
        when(observationRepository.findLatestForProducts(anyCollection(), eq(ObservationStatus.ACCEPTED))).thenReturn(latest);
        when(verdictRepository.findLatestForProducts(anyCollection())).thenReturn(verdicts);
    }

    @Test
    void wordsFindPricedProductsAndLowestSortsCheapestFirst() {
        List<ProductSummaryResponse> found = service.search("earbuds", null, null, "lowest");
        assertThat(found).extracting(ProductSummaryResponse::productId).containsExactly(11L, 10L); // 13 has no price
        assertThat(found.get(0).verdict()).isEqualTo(Verdict.GENUINE);
    }

    @Test
    void verdictAndStoreFiltersNarrowTheList() {
        assertThat(service.search("earbuds", null, "INFLATED", null)).extracting(ProductSummaryResponse::productId)
                .containsExactly(10L);
        assertThat(service.search("", null, "EARLY", null)).extracting(ProductSummaryResponse::productId)
                .containsExactly(12L); // no verdict yet = early tracking
        assertThat(service.search(null, "sample store", null, "newest")).extracting(ProductSummaryResponse::productId)
                .containsExactly(12L, 11L);
    }

    @Test
    void pastedAddressSearchesByPageAddressWithoutQuery() {
        when(productRepository.findTop20ByUrlStartingWith("https://daraz.pk/p10")).thenReturn(List.of(earbudsDaraz));
        assertThat(service.search("https://daraz.pk/p10?spm=abc#reviews", null, null, null))
                .extracting(ProductSummaryResponse::productId).containsExactly(10L);
    }

    @Test
    void badFiltersAndOneLetterSearchesAreRejected() {
        assertThatThrownBy(() -> service.search("e", null, null, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.search("earbuds", null, "MAYBE", null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.search("earbuds", null, null, "random")).isInstanceOf(ValidationException.class);
    }

    @Test
    void noMatchingProductsMeansNoPriceQueries() {
        assertThat(service.search("earbuds", "Nowhere", null, null)).isEmpty();
        verify(observationRepository, never()).findLatestForProducts(any(), any());
    }
}

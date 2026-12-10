package com.pricepulse.service;

import com.pricepulse.TestUsers;
import com.pricepulse.dto.ComparisonResponse;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** Cross-store comparison of normalised product titles. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductComparisonTest {

    @Mock private ProductRepository productRepository;
    @Mock private PriceObservationRepository observationRepository;
    @Mock private DiscountVerdictRepository verdictRepository;
    @InjectMocks private ProductService service;

    private static Store store(long id, String name) {
        Store store = new Store(name, name.toLowerCase() + ".pk", "PKR", true);
        ReflectionTestUtils.setField(store, "id", id);
        return store;
    }

    private static Product product(long id, Store store, String title) {
        Product product = new Product(store, "sku" + id, title, "https://" + store.getDomain() + "/p" + id, null);
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private void latestPrice(Product product, String price) {
        PriceObservation observation = new PriceObservation(product, TestUsers.shopper(1L, "s@pp.pk"),
                new BigDecimal(price), null, false, Instant.now());
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(eq(product), eq(ObservationStatus.ACCEPTED)))
                .thenReturn(Optional.of(observation));
    }

    @Test
    void titlesAreNormalisedIntoWords() {
        assertThat(ProductService.normalisedWords("Haier 20L Solo Microwave Oven, HMW-20SKB!"))
                .containsExactlyInAnyOrder("haier", "20l", "solo", "microwave", "oven", "hmw", "20skb");
        assertThat(ProductService.similarityPercent(
                ProductService.normalisedWords("Haier 20L Solo Microwave Oven HMW-20SKB"),
                ProductService.normalisedWords("HAIER Solo Microwave Oven HMW-20SKB (20L)"))).isEqualTo(100);
    }

    @Test
    void sameProductAtOtherStoresCheapestFirstAndUnrelatedOnesLeftOut() {
        Store daraz = store(1, "Daraz");
        Store priceoye = store(2, "PriceOye");
        Store telemart = store(3, "Telemart");
        Product original = product(10, daraz, "Haier 20L Solo Microwave Oven HMW-20SKB");
        Product atPriceoye = product(11, priceoye, "HAIER Solo Microwave Oven HMW-20SKB 20L");
        Product atTelemart = product(12, telemart, "Haier HMW-20SKB Microwave Oven 20L Solo");
        Product unrelated = product(13, telemart, "Haier 1.5 Ton Inverter AC");
        Product sameStore = product(14, daraz, "Haier 20L Solo Microwave Oven HMW-20SKB Black");
        when(productRepository.findById(10L)).thenReturn(Optional.of(original));
        when(productRepository.findTop100ByTitleContainingIgnoreCase(anyString()))
                .thenReturn(List.of(original, atPriceoye, atTelemart, unrelated, sameStore));
        latestPrice(atPriceoye, "12999");
        latestPrice(atTelemart, "12499");
        latestPrice(unrelated, "99999");
        latestPrice(sameStore, "11999");

        List<ComparisonResponse> result = service.compare(10L);

        assertThat(result).extracting(ComparisonResponse::storeName).containsExactly("Telemart", "PriceOye");
        assertThat(result.get(0).latestPrice()).isEqualByComparingTo("12499");
        assertThat(result.get(0).similarityPercent()).isEqualTo(100);
    }

    @Test
    void oneRowPerStoreWithTheClosestMatchThenTheCheapest() {
        Store outfitters = store(1, "Outfitters");
        Store hanger = store(2, "Hanger");
        Product original = product(10, outfitters, "Sleeveless Cable Knit Sweater");
        Product close = product(11, hanger, "Sleeveless Cable Knit Sweater Red");
        Product closeCopy = product(12, hanger, "Sleeveless Cable Knit Sweater Red");
        Product looser = product(13, hanger, "Cable Knit Sweater");
        when(productRepository.findById(10L)).thenReturn(Optional.of(original));
        when(productRepository.findTop100ByTitleContainingIgnoreCase(anyString()))
                .thenReturn(List.of(original, close, closeCopy, looser));
        latestPrice(close, "6800");
        latestPrice(closeCopy, "6500");
        latestPrice(looser, "5500");

        List<ComparisonResponse> result = service.compare(10L);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).productId()).isEqualTo(12L);
        assertThat(result.get(0).latestPrice()).isEqualByComparingTo("6500");
    }

    @Test
    void productWithoutAnyPriceAtTheOtherStoreIsLeftOut() {
        Store daraz = store(1, "Daraz");
        Store other = store(2, "Other");
        Product original = product(10, daraz, "Wireless Earbuds Pro");
        Product noPrice = product(11, other, "Wireless Earbuds Pro");
        when(productRepository.findById(10L)).thenReturn(Optional.of(original));
        when(productRepository.findTop100ByTitleContainingIgnoreCase(anyString())).thenReturn(List.of(original, noPrice));
        when(observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(any(), any())).thenReturn(Optional.empty());

        assertThat(service.compare(10L)).isEmpty();
    }
}

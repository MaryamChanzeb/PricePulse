package com.pricepulse.service;

import com.pricepulse.exception.PageFetchException;
import com.pricepulse.exception.UnreadablePageException;
import com.pricepulse.exception.UnsupportedStoreException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.tracker.FetchedPage;
import com.pricepulse.tracker.PageFetcher;
import com.pricepulse.tracker.PageReaders;
import com.pricepulse.tracker.StructuredDataPageReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** "+ Add by link": the server reads the pasted page itself and adds the product to the watchlist. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LinkWatchServiceTest {

    private static final String PAGE = "https://lamps.pk/products/desk-lamp";

    @Mock private StoreRepository storeRepository;
    @Mock private ProductRepository productRepository;
    @Mock private AutomaticObservationService automaticObservations;
    @Mock private WatchlistService watchlistService;
    @Mock private PageFetcher fetcher;

    private LinkWatchService service;
    private Store shop;

    @BeforeEach
    void setUp() {
        service = new LinkWatchService(storeRepository, productRepository, automaticObservations, watchlistService, fetcher,
                new PageReaders(List.of(new StructuredDataPageReader())));
        shop = new Store("Lamps", "lamps.pk", "PKR", true);
        ReflectionTestUtils.setField(shop, "id", 3L);
        Product lamp = new Product(shop, "L-1", "Desk Lamp", PAGE, null);
        ReflectionTestUtils.setField(lamp, "id", 9L);
        when(storeRepository.findByDomain("lamps.pk")).thenReturn(Optional.of(shop));
        when(storeRepository.save(any(Store.class))).thenReturn(shop);
        when(productRepository.findByStoreAndStoreSku(shop, "L-1")).thenReturn(Optional.of(lamp));
        pageAnswers(PAGE, "{\"@type\":\"Product\",\"name\":\"Desk Lamp\",\"sku\":\"L-1\",\"offers\":{\"price\":\"1500\"}}");
    }

    private void pageAnswers(String finalAddress, String productJson) {
        when(fetcher.fetchPage(URI.create(PAGE))).thenReturn(new FetchedPage(URI.create(finalAddress), "text/html",
                "<script type=\"application/ld+json\">" + productJson + "</script>"));
    }

    @Test
    void theProductIsReadSavedAndWatchedWithTheGivenTarget() {
        service.add(1L, "  " + PAGE + "?utm_source=mail#reviews ", new BigDecimal("1200"));

        verify(automaticObservations).recordDiscovered(eq(3L), eq(PAGE), any(), any()); // no tracking parameters
        verify(watchlistService).add(1L, 9L, new BigDecimal("1200"));
    }

    @Test
    void withoutATargetItIsFivePercentBelowThePriceOnThePage() {
        service.add(1L, PAGE, null);

        verify(watchlistService).add(1L, 9L, new BigDecimal("1425"));
    }

    @Test
    void aShopSeenForTheFirstTimeIsAddedOnlyWhenThePageCouldBeRead() {
        when(storeRepository.findByDomain("lamps.pk")).thenReturn(Optional.empty());
        service.add(1L, PAGE, null);
        verify(storeRepository).save(any(Store.class));
    }

    @Test
    void aPageWithoutAProductAddsNothing() {
        when(storeRepository.findByDomain("lamps.pk")).thenReturn(Optional.empty());
        pageAnswers(PAGE, "{\"@type\":\"Organization\"}");

        assertThatThrownBy(() -> service.add(1L, PAGE, null)).isInstanceOf(UnreadablePageException.class);
        verify(storeRepository, never()).save(any());
        verify(watchlistService, never()).add(any(), any(), any());
    }

    @Test
    void aBlockedPageGivesAClearMessage() {
        when(fetcher.fetchPage(any())).thenThrow(new PageFetchException("The site answered HTTP 403", 403));

        assertThatThrownBy(() -> service.add(1L, PAGE, null))
                .isInstanceOf(UnreadablePageException.class).hasMessageContaining("extension");
    }

    @Test
    void aLinkThatLeadsToAnotherShopIsRefused() {
        pageAnswers("https://other.pk/p/1", "{\"@type\":\"Product\",\"name\":\"X\",\"sku\":\"L-1\",\"offers\":{\"price\":\"5\"}}");

        assertThatThrownBy(() -> service.add(1L, PAGE, null)).isInstanceOf(UnreadablePageException.class);
        verify(automaticObservations, never()).recordDiscovered(any(), anyString(), any(), any());
    }

    @Test
    void aDisabledStoreIsRefusedBeforeThePageIsRead() {
        shop.disable();

        assertThatThrownBy(() -> service.add(1L, PAGE, null)).isInstanceOf(UnsupportedStoreException.class);
        verify(fetcher, never()).fetchPage(any());
    }

    @Test
    void notAWebAddressAndTooManyLinksAreRefused() {
        assertThatThrownBy(() -> service.add(1L, "file:///etc/passwd", null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.add(1L, "desk lamp", null)).isInstanceOf(ValidationException.class);
        service.add(1L, PAGE, null);
        assertThatThrownBy(() -> service.add(1L, PAGE, null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("wait a few seconds");
        service.add(2L, PAGE, null); // another shopper does not have to wait
    }
}

package com.pricepulse.service;

import com.pricepulse.TestTracker;
import com.pricepulse.dto.DiscoveryResponse;
import com.pricepulse.exception.PageFetchException;
import com.pricepulse.model.Store;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.service.AutomaticObservationService.Outcome;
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

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A new shop: more of its products are found through its sitemap (or the page's links) and recorded. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StoreDiscoveryServiceTest {

    private static final String START = "https://lamps.pk/products/desk-lamp";

    @Mock private StoreRepository storeRepository;
    @Mock private AutomaticObservationService automaticObservations;
    @Mock private PageFetcher fetcher;

    private StoreDiscoveryService service;

    @BeforeEach
    void setUp() {
        service = new StoreDiscoveryService(storeRepository, automaticObservations, fetcher,
                new PageReaders(List.of(new StructuredDataPageReader())), TestTracker.defaults());
        Store shop = new Store("lamps.pk", "lamps.pk", "PKR", true);
        ReflectionTestUtils.setField(shop, "id", 3L);
        when(storeRepository.findById(3L)).thenReturn(Optional.of(shop));
        when(automaticObservations.recordDiscovered(eq(3L), anyString(), any(), any())).thenReturn(Outcome.RECORDED);
        doThrow(new PageFetchException("The site answered HTTP 404", 404)).when(fetcher).fetchPage(any());
    }

    private void page(String url, String body) {
        doReturn(new FetchedPage(URI.create(url), "text/html", body)).when(fetcher).fetchPage(URI.create(url));
    }

    private static String product(String sku, String price) {
        return "<script type=\"application/ld+json\">{\"@type\":\"Product\",\"name\":\"Lamp " + sku + "\",\"sku\":\""
                + sku + "\",\"offers\":{\"price\":\"" + price + "\"}}</script>";
    }

    @Test
    void productsAreFoundThroughTheSitemapIndexListedInRobotsTxt() {
        when(fetcher.sitemapsOf(URI.create("https://lamps.pk/"))).thenReturn(List.of("https://lamps.pk/sitemap_index.xml"));
        page("https://lamps.pk/sitemap_index.xml", """
                <sitemapindex><sitemap><loc>https://lamps.pk/sitemap_pages.xml</loc></sitemap>
                <sitemap><loc>https://lamps.pk/sitemap_products_1.xml</loc></sitemap></sitemapindex>
                """);
        page("https://lamps.pk/sitemap_products_1.xml", """
                <urlset><url><loc>https://lamps.pk/products/floor-lamp</loc></url>
                <url><loc>https://www.lamps.pk/products/wall-lamp</loc></url>
                <url><loc>https://lamps.pk/products/desk-lamp</loc></url>
                <url><loc>https://other.pk/products/not-ours</loc></url>
                <url><loc>https://lamps.pk/about-us</loc></url></urlset>
                """);
        page("https://lamps.pk/products/floor-lamp", product("F-1", "3000"));
        page("https://www.lamps.pk/products/wall-lamp", product("W-1", "2000"));

        DiscoveryResponse result = service.discover(3L, START);

        assertThat(result.linksFound()).isEqualTo(2); // not the start page, not another shop, not "about us"
        assertThat(result.productsRecorded()).isEqualTo(2);
        verify(automaticObservations).recordDiscovered(eq(3L), eq("https://lamps.pk/products/floor-lamp"),
                any(), any());
    }

    @Test
    void withoutASitemapTheLinksOnTheShoppersPageAreUsed() {
        page(START, "<a href='/products/floor-lamp'>Floor</a><a href='/cart'>Cart</a><a href='#reviews'>Reviews</a>");
        page("https://lamps.pk/products/floor-lamp", product("F-1", "3000"));

        DiscoveryResponse result = service.discover(3L, START);

        assertThat(result.linksFound()).isEqualTo(1);
        assertThat(result.productsRecorded()).isEqualTo(1);
    }

    @Test
    void aShopThatBlocksEverythingGivesAnEmptyResultInsteadOfAnError() {
        DiscoveryResponse result = service.discover(3L, START);

        assertThat(result.productsRecorded()).isZero();
        assertThat(result.message()).startsWith("No product addresses found");
        verify(automaticObservations, never()).recordDiscovered(any(), any(), any(), any());
    }
}

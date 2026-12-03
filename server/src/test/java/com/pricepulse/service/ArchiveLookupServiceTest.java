package com.pricepulse.service;

import com.pricepulse.TestTracker;
import com.pricepulse.dto.ArchiveLookupResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.PageFetchException;
import com.pricepulse.service.AutomaticObservationService.ArchivedPrice;
import com.pricepulse.service.AutomaticObservationService.TrackTarget;
import com.pricepulse.tracker.FetchedPage;
import com.pricepulse.tracker.PageFetcher;
import com.pricepulse.tracker.PageReaders;
import com.pricepulse.tracker.SampleStorePageReader;
import com.pricepulse.tracker.StructuredDataPageReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Cold-start history from the Internet Archive, with prepared archive answers (no network). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ArchiveLookupServiceTest {

    private static final String PAGE = "https://lamps.pk/products/desk-lamp";

    @Mock private AutomaticObservationService automaticObservations;
    @Mock private ProductService productService;
    @Mock private PageFetcher fetcher;

    private ArchiveLookupService service;

    @BeforeEach
    void setUp() {
        PageReaders readers = new PageReaders(List.of(new SampleStorePageReader(), new StructuredDataPageReader()));
        service = new ArchiveLookupService(automaticObservations, productService, fetcher, readers, TestTracker.defaults());
        when(automaticObservations.claimArchiveLookup(eq(7L), anyBoolean(), any()))
                .thenReturn(Optional.of(new TrackTarget(7L, PAGE + "?spm=abc", "L-1", "Desk Lamp")));
        when(productService.latestVerdict(7L)).thenReturn(VerdictResponse.notAnalysedYet(7L));
        when(automaticObservations.recordArchived(eq(7L), anyList(), any())).thenAnswer(call -> ((List<?>) call.getArgument(1)).size());
    }

    private static String lampPage(String price) {
        return "<script type=\"application/ld+json\">{\"@type\":\"Product\",\"name\":\"Desk Lamp\",\"sku\":\"L-1\","
                + "\"offers\":{\"price\":\"" + price + "\"}}</script>";
    }

    private void archiveAnswers(String cdxJson) {
        when(fetcher.fetchFromArchive(argThat(uri -> uri != null && uri.getPath().startsWith("/cdx/"))))
                .thenReturn(new FetchedPage(URI.create("https://web.archive.org/cdx/search/cdx"), "application/json", cdxJson));
    }

    @Test
    void pricesFromArchivedCopiesAreAddedWithTheCopiesDates() {
        archiveAnswers("[[\"timestamp\",\"original\"],[\"20261020083000\",\"" + PAGE + "\"],[\"20261110120000\",\"" + PAGE + "\"]]");
        when(fetcher.fetchFromArchive(URI.create("https://web.archive.org/web/20261020083000id_/" + PAGE)))
                .thenReturn(new FetchedPage(URI.create("https://web.archive.org/x"), "text/html", lampPage("1,600")));
        when(fetcher.fetchFromArchive(URI.create("https://web.archive.org/web/20261110120000id_/" + PAGE)))
                .thenReturn(new FetchedPage(URI.create("https://web.archive.org/y"), "text/html", lampPage("1550")));

        ArchiveLookupResponse result = service.lookup(7L, false);

        assertThat(result.copiesFound()).isEqualTo(2);
        assertThat(result.pricesAdded()).isEqualTo(2);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ArchivedPrice>> prices = ArgumentCaptor.forClass(List.class);
        verify(automaticObservations).recordArchived(eq(7L), prices.capture(), any());
        assertThat(prices.getValue().get(0).observedAt()).isEqualTo(Instant.parse("2026-10-20T08:30:00Z"));
        assertThat(prices.getValue().get(0).product().price()).isEqualByComparingTo("1600");
        assertThat(prices.getValue().get(1).product().sku()).isEqualTo("L-1");
    }

    @Test
    void theArchiveIsAskedForThePageAddressWithoutTrackingParameters() {
        archiveAnswers("[]");

        service.lookup(7L, false);

        verify(fetcher).fetchFromArchive(argThat(uri -> uri.toString().contains(
                "url=https%3A%2F%2Flamps.pk%2Fproducts%2Fdesk-lamp&output=json") && uri.toString().contains("limit=5")));
    }

    @Test
    void noCopyAnUnreadableCopyOrAnArchiveThatDoesNotAnswerAddNothing() {
        archiveAnswers("[]");
        assertThat(service.lookup(7L, false).message()).contains("no copy");

        archiveAnswers("[[\"timestamp\",\"original\"],[\"20261020083000\",\"" + PAGE + "\"]]");
        when(fetcher.fetchFromArchive(argThat(uri -> uri != null && uri.getPath().startsWith("/web/"))))
                .thenThrow(new PageFetchException("The site answered HTTP 404", 404));
        assertThat(service.lookup(7L, false).pricesAdded()).isZero();

        when(fetcher.fetchFromArchive(argThat(uri -> uri != null && uri.getPath().startsWith("/cdx/"))))
                .thenThrow(new PageFetchException("Could not reach web.archive.org"));
        assertThat(service.lookup(7L, false).message()).startsWith("The Internet Archive did not answer");
        verify(automaticObservations, never()).recordArchived(any(), any(), any());
    }

    @Test
    void aProductThatAlreadyHasEnoughHistoryIsNotLookedUp() {
        when(automaticObservations.claimArchiveLookup(eq(7L), eq(false), any())).thenReturn(Optional.empty());

        assertThat(service.lookup(7L, false).message()).startsWith("Not needed");
        verify(fetcher, never()).fetchFromArchive(any());
    }

    @Test
    void trackingPartsOfAnAddressAreRemoved() {
        assertThat(ArchiveLookupService.withoutQuery("https://a.pk/p/1?spm=x#top")).isEqualTo("https://a.pk/p/1");
        assertThat(ArchiveLookupService.withoutQuery("https://a.pk/p/1")).isEqualTo("https://a.pk/p/1");
    }
}

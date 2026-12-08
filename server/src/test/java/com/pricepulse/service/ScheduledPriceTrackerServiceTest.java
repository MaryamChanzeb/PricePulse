package com.pricepulse.service;

import com.pricepulse.TestTracker;
import com.pricepulse.dto.TrackerRunResponse;
import com.pricepulse.exception.PageFetchException;
import com.pricepulse.service.AutomaticObservationService.Outcome;
import com.pricepulse.service.AutomaticObservationService.TrackTarget;
import com.pricepulse.tracker.FetchedPage;
import com.pricepulse.tracker.PageFetcher;
import com.pricepulse.tracker.PageReaders;
import com.pricepulse.tracker.SampleStorePageReader;
import com.pricepulse.tracker.StructuredDataPageReader;
import com.pricepulse.tracker.TrackerConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** One run of the 6-hourly tracker: every page is tried, and a page that cannot be read never stops the run. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ScheduledPriceTrackerServiceTest {

    private static final String SPEAKER = "http://localhost:8080/sample-store/speaker-mini.html";
    private static final String BLOCKED = "https://blocked.pk/products/a";
    private static final String NO_DATA = "https://plain.pk/products/b";

    @Mock private AutomaticObservationService automaticObservations;
    @Mock private PageFetcher fetcher;

    private ScheduledPriceTrackerService service;

    @BeforeEach
    void setUp() {
        PageReaders readers = new PageReaders(List.of(new SampleStorePageReader(), new StructuredDataPageReader()));
        service = new ScheduledPriceTrackerService(automaticObservations, fetcher, readers, TestTracker.defaults());
        when(automaticObservations.targetsToTrack(any(), anyInt())).thenReturn(List.of(
                new TrackTarget(1L, SPEAKER, "speaker-mini", "Bluetooth Speaker Mini"),
                new TrackTarget(2L, BLOCKED, "A", "Blocked item"),
                new TrackTarget(3L, NO_DATA, "B", "Plain item")));
        when(fetcher.fetchPage(URI.create(SPEAKER))).thenReturn(new FetchedPage(URI.create(SPEAKER), "text/html",
                "<main data-product-sku=\"speaker-mini\"><h1 class=\"product-title\">Bluetooth Speaker Mini</h1>"
                        + "<span class=\"price-now\">Rs. 2,799</span></main>"));
        when(fetcher.fetchPage(URI.create(BLOCKED)))
                .thenThrow(new PageFetchException("The shop's robots.txt does not allow reading /products/a"));
        when(fetcher.fetchPage(URI.create(NO_DATA)))
                .thenReturn(new FetchedPage(URI.create(NO_DATA), "text/html", "<h1>Item</h1>"));
        when(automaticObservations.recordTracked(eq(1L), any(), any())).thenReturn(Outcome.RECORDED);
    }

    @Test
    void readablePagesAreRecordedAndTheOthersAreNotedAndSkipped() {
        TrackerRunResponse result = service.runNow();

        assertThat(result.started()).isTrue();
        assertThat(result.pagesChecked()).isEqualTo(3);
        assertThat(result.pricesRecorded()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.notReadable()).isEqualTo(1);
        assertThat(result.problems()).anyMatch(p -> p.startsWith("Blocked item: The shop's robots.txt"));
        verify(automaticObservations).recordTracked(eq(1L),
                argThat(p -> p.price().compareTo(new java.math.BigDecimal("2799")) == 0), any());
        verify(automaticObservations).markTracked(eq(2L), any()); // tried: not retried at once
        verify(automaticObservations).markTracked(eq(3L), any());
    }

    @Test
    void aShopThatAnswersTooManyRequestsIsLeftAloneForTheRestOfTheRun() {
        when(automaticObservations.targetsToTrack(any(), anyInt())).thenReturn(List.of(
                new TrackTarget(4L, "https://busy.pk/products/a", "A", "First"),
                new TrackTarget(1L, SPEAKER, "speaker-mini", "Bluetooth Speaker Mini"),
                new TrackTarget(5L, "https://busy.pk/products/b", "B", "Second")));
        when(fetcher.fetchPage(URI.create("https://busy.pk/products/a")))
                .thenThrow(new PageFetchException("The site answered HTTP 429", 429));

        TrackerRunResponse result = service.runNow();

        assertThat(result.pagesChecked()).isEqualTo(2);
        assertThat(result.pricesRecorded()).isEqualTo(1);
        verify(fetcher, never()).fetchPage(URI.create("https://busy.pk/products/b"));
        verify(automaticObservations, never()).markTracked(eq(5L), any()); // still first in line next time
    }

    @Test
    void theSixHourlyRunDoesNothingWhenTheTrackerIsSwitchedOff() {
        TrackerConfig on = TestTracker.defaults();
        TrackerConfig off = new TrackerConfig(false, on.maxProductsPerRun(), on.maxPerStorePerRun(), on.recentDays(),
                on.retryAfterHours(), on.unwatchedEveryHours(), 0, on.timeoutSeconds(), on.maxPageKb(), on.userAgent(), on.allowedLocalHosts(), true, 20, true,
                on.archiveBaseUrl(), 60, 5);
        ScheduledPriceTrackerService switchedOff = new ScheduledPriceTrackerService(automaticObservations, fetcher,
                new PageReaders(List.of(new StructuredDataPageReader())), off);

        switchedOff.scheduledRun();

        verify(automaticObservations, never()).targetsToTrack(any(), anyInt());
    }
}

package com.pricepulse.service;

import com.pricepulse.dto.TrackerRunResponse;
import com.pricepulse.exception.PageFetchException;
import com.pricepulse.service.AutomaticObservationService.Outcome;
import com.pricepulse.service.AutomaticObservationService.TrackTarget;
import com.pricepulse.tracker.PageFetcher;
import com.pricepulse.tracker.PageProduct;
import com.pricepulse.tracker.PageReaders;
import com.pricepulse.tracker.TrackerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The automatic price tracker: every 6 hours (pricepulse.tracker.interval) the server reads product pages
 * again and records the price, so the history grows - and alerts fire - even when no shopper visits the page.
 * Nobody has to press Watch: every product a shopper scrolled past is read about once a day, a watched one every run.
 *
 * Polite and safe: at most maxProductsPerRun pages per run, a pause between pages, robots.txt obeyed, private
 * addresses refused (HttpPageFetcher). A page that cannot be read is noted and skipped; the run carries on.
 */
@Service
public class ScheduledPriceTrackerService {

    private static final Logger log = LoggerFactory.getLogger(ScheduledPriceTrackerService.class);
    private static final int MAX_PROBLEMS = 20;
    static final int MAX_MANUAL_RUN = 100;

    private final AutomaticObservationService automaticObservations;
    private final PageFetcher fetcher;
    private final PageReaders readers;
    private final TrackerConfig config;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public ScheduledPriceTrackerService(AutomaticObservationService automaticObservations, PageFetcher fetcher,
                                        PageReaders readers, TrackerConfig config) {
        this.automaticObservations = automaticObservations;
        this.fetcher = fetcher;
        this.readers = readers;
        this.config = config;
    }

    /** Runs by itself: first after pricepulse.tracker.initial-delay, then pricepulse.tracker.interval after each run. */
    @Scheduled(initialDelayString = "${pricepulse.tracker.initial-delay:PT5M}",
               fixedDelayString = "${pricepulse.tracker.interval:PT6H}")
    public void scheduledRun() {
        if (!config.enabled()) {
            return;
        }
        TrackerRunResponse result = run(config.maxProductsPerRun());
        log.info("Price tracker: {} pages checked, {} prices recorded, {} held for review, {} unchanged, "
                        + "{} not readable, {} failed", result.pagesChecked(), result.pricesRecorded(),
                result.pricesFlagged(), result.unchanged(), result.notReadable(), result.failed());
    }

    /** The admin's "Check prices now": a shorter run, because the admin waits for the answer. */
    public TrackerRunResponse runNow() {
        return run(Math.min(MAX_MANUAL_RUN, config.maxProductsPerRun()));
    }

    /** Only one run at a time. */
    private TrackerRunResponse run(int limit) {
        if (!running.compareAndSet(false, true)) {
            return TrackerRunResponse.alreadyRunning();
        }
        try {
            return trackAll(limit);
        } finally {
            running.set(false);
        }
    }

    private TrackerRunResponse trackAll(int limit) {
        int checked = 0;
        int recorded = 0;
        int flagged = 0;
        int unchanged = 0;
        int notReadable = 0;
        int failed = 0;
        List<String> problems = new ArrayList<>();

        List<TrackTarget> targets = automaticObservations.targetsToTrack(Instant.now(), limit);
        Set<String> busyShops = new HashSet<>(); // answered "too many requests": left alone until the next run
        for (TrackTarget target : targets) {
            String shop = shopOf(target.url());
            if (busyShops.contains(shop)) {
                continue;
            }
            if (checked > 0) {
                pause();
            }
            checked++;
            try {
                Optional<PageProduct> read = readers.read(fetcher.fetchPage(URI.create(target.url())));
                if (read.isEmpty()) {
                    automaticObservations.markTracked(target.productId(), Instant.now());
                    notReadable++;
                    note(problems, target, "no price could be read from the page");
                    continue;
                }
                Outcome outcome = automaticObservations.recordTracked(target.productId(), read.get(), Instant.now());
                switch (outcome) {
                    case RECORDED -> recorded++;
                    case FLAGGED -> flagged++;
                    case ALREADY_RECENT -> unchanged++;
                    case OTHER_PRODUCT, STORE_DISABLED -> {
                        notReadable++;
                        note(problems, target, outcome == Outcome.OTHER_PRODUCT
                                ? "the address now shows another product" : "the store is disabled");
                    }
                }
            } catch (PageFetchException | IllegalArgumentException blocked) {
                // graceful fallback: the shop blocks automated reading, is down, or the address is not allowed
                automaticObservations.markTracked(target.productId(), Instant.now());
                failed++;
                note(problems, target, blocked.getMessage());
                if (blocked instanceof PageFetchException answer && (answer.getStatus() == 429 || answer.getStatus() == 503)) {
                    busyShops.add(shop);
                }
            } catch (RuntimeException unexpected) {
                failed++;
                note(problems, target, "unexpected error");
                log.warn("Price tracker could not record product {}", target.productId(), unexpected);
            }
        }
        return new TrackerRunResponse(true, checked, recorded, flagged, unchanged, notReadable, failed, problems);
    }

    private static String shopOf(String url) {
        return url.replaceFirst("^(https?://[^/]+).*$", "$1");
    }

    private void pause() {
        if (config.requestDelayMs() <= 0) {
            return;
        }
        try {
            Thread.sleep(config.requestDelayMs());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void note(List<String> problems, TrackTarget target, String reason) {
        if (problems.size() < MAX_PROBLEMS) {
            problems.add(target.title() + ": " + reason);
        }
    }
}

package com.pricepulse.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pricepulse.dto.ArchiveLookupResponse;
import com.pricepulse.exception.PageFetchException;
import com.pricepulse.service.AutomaticObservationService.ArchivedPrice;
import com.pricepulse.service.AutomaticObservationService.TrackTarget;
import com.pricepulse.tracker.FetchedPage;
import com.pricepulse.tracker.PageFetcher;
import com.pricepulse.tracker.PageProduct;
import com.pricepulse.tracker.PageReaders;
import com.pricepulse.tracker.TrackerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Cold-start history from the Internet Archive (Wayback Machine). When a product has fewer than 3 prices, the
 * server asks the archive's free CDX API which copies of the product page it saved in the last 60 days, reads the
 * price from up to 5 of them and adds those prices to the history with the copies' own dates. With prices from
 * several weeks back, the full rules can often give a real verdict on the shopper's FIRST visit.
 *
 * Runs in the background right after the shopper's first price is saved (the extension asks again a few seconds
 * later). No archived copy, an archive that does not answer, or a copy without a readable price: nothing is added
 * and Early Tracking carries on as before (graceful fallback).
 */
@Service
public class ArchiveLookupService {

    private static final Logger log = LoggerFactory.getLogger(ArchiveLookupService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AutomaticObservationService automaticObservations;
    private final ProductService productService;
    private final PageFetcher fetcher;
    private final PageReaders readers;
    private final TrackerConfig config;

    public ArchiveLookupService(AutomaticObservationService automaticObservations, ProductService productService,
                                PageFetcher fetcher, PageReaders readers, TrackerConfig config) {
        this.automaticObservations = automaticObservations;
        this.productService = productService;
        this.fetcher = fetcher;
        this.readers = readers;
        this.config = config;
    }

    /** After a shopper's price was saved for a product with too little history. Background thread. */
    @Async
    @TransactionalEventListener
    public void onHistoryNeeded(TrackerEvents.HistoryNeeded event) {
        if (!config.archiveEnabled()) {
            return;
        }
        try {
            ArchiveLookupResponse result = lookup(event.productId(), false);
            log.info("Internet Archive lookup for product {}: {}", event.productId(), result.message());
        } catch (RuntimeException unexpected) {
            log.warn("Internet Archive lookup for product {} failed", event.productId(), unexpected);
        }
    }

    /**
     * Looks for older prices of one product. force = true (admin) asks again even if it was asked before or the
     * product already has enough prices.
     */
    public ArchiveLookupResponse lookup(Long productId, boolean force) {
        Instant now = Instant.now();
        Optional<TrackTarget> claimed = automaticObservations.claimArchiveLookup(productId, force, now);
        if (claimed.isEmpty()) {
            return response(productId, 0, 0, "Not needed: the product already has enough prices or was looked up before");
        }
        TrackTarget target = claimed.get();
        String pageUrl = withoutQuery(target.url());

        List<String[]> copies;
        try {
            copies = listCopies(pageUrl, now);
        } catch (PageFetchException archiveDown) {
            return response(productId, 0, 0, "The Internet Archive did not answer: " + archiveDown.getMessage());
        }
        if (copies.isEmpty()) {
            return response(productId, 0, 0, "The Internet Archive has no copy of this page from the last "
                    + config.archiveLookbackDays() + " days");
        }

        List<ArchivedPrice> prices = new ArrayList<>();
        for (String[] copy : copies) {
            readCopy(copy[0], copy[1]).ifPresent(prices::add);
        }
        if (prices.isEmpty()) {
            return response(productId, copies.size(), 0, "No price could be read from the archived copies");
        }
        int added = automaticObservations.recordArchived(productId, prices, Instant.now());
        return response(productId, copies.size(), added,
                added + " older price(s) added from " + copies.size() + " archived copies");
    }

    /** Rows of [timestamp, original address] from the CDX API: one copy per day, answered 200, newest window. */
    List<String[]> listCopies(String pageUrl, Instant now) {
        String from = DAY.format(LocalDateTime.ofInstant(now.minus(Duration.ofDays(config.archiveLookbackDays())), ZoneOffset.UTC));
        URI api = URI.create(config.archiveBaseUrl() + "/cdx/search/cdx?url="
                + URLEncoder.encode(pageUrl, StandardCharsets.UTF_8)
                + "&output=json&from=" + from + "&filter=statuscode:200&collapse=timestamp:8"
                + "&fl=timestamp,original&limit=" + config.archiveMaxSnapshots());
        String body = fetcher.fetchFromArchive(api).body();
        List<String[]> copies = new ArrayList<>();
        JsonNode rows;
        try {
            rows = body == null || body.isBlank() ? null : JSON.readTree(body);
        } catch (Exception notJson) {
            throw new PageFetchException("The archive's answer could not be read");
        }
        if (rows == null || !rows.isArray()) {
            return copies;
        }
        for (JsonNode row : rows) {
            if (row.size() < 2 || "timestamp".equals(row.get(0).asText())) {
                continue; // the first row is the column names
            }
            copies.add(new String[] {row.get(0).asText(), row.get(1).asText()});
        }
        return copies;
    }

    /** Reads one archived copy as if it were the shop page at its original address. Empty when unreadable. */
    private Optional<ArchivedPrice> readCopy(String timestamp, String original) {
        Instant observedAt;
        URI originalUri;
        URI copyUri;
        try {
            observedAt = LocalDateTime.parse(timestamp, TIMESTAMP).toInstant(ZoneOffset.UTC);
            originalUri = URI.create(original);
            // "id_" asks for the page exactly as saved, without the archive's own toolbar and rewritten links
            copyUri = URI.create(config.archiveBaseUrl() + "/web/" + timestamp + "id_/" + original);
        } catch (DateTimeParseException | IllegalArgumentException badRow) {
            return Optional.empty();
        }
        try {
            FetchedPage copy = fetcher.fetchFromArchive(copyUri);
            Optional<PageProduct> read = readers.read(copy.at(originalUri));
            return read.map(product -> new ArchivedPrice(observedAt, product));
        } catch (PageFetchException unreadable) {
            return Optional.empty();
        }
    }

    private ArchiveLookupResponse response(Long productId, int copies, int added, String message) {
        return new ArchiveLookupResponse(productId, copies, added, message, productService.latestVerdict(productId));
    }

    /** The archive files a page under its address; shop links often carry tracking parameters after "?". */
    static String withoutQuery(String url) {
        int cut = url.length();
        for (char mark : new char[] {'?', '#'}) {
            int at = url.indexOf(mark);
            if (at >= 0 && at < cut) {
                cut = at;
            }
        }
        return url.substring(0, cut);
    }
}

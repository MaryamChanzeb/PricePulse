package com.pricepulse.service;

import com.pricepulse.dto.WatchItemResponse;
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
import com.pricepulse.tracker.PageProduct;
import com.pricepulse.tracker.PageReaders;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "+ Add by link" of wireframe Screen 2: the shopper pastes a product page address on the dashboard, the server reads
 * that public page once and puts the product on the watchlist. The price is read by the server, never typed by the
 * shopper, and is saved through AutomaticObservationService with the same checks as every collected price.
 *
 * PageFetcher only opens public addresses, obeys robots.txt and limits time and size. The page is read before any
 * database transaction starts, so no connection waits for a shop.
 */
@Service
public class LinkWatchService {

    static final Duration PAUSE_BETWEEN_LINKS = Duration.ofSeconds(5);
    private static final BigDecimal DEFAULT_TARGET_FACTOR = new BigDecimal("0.95"); // as "Watch Price & Track"

    private final Map<Long, Instant> lastLink = new ConcurrentHashMap<>();
    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final AutomaticObservationService automaticObservations;
    private final WatchlistService watchlistService;
    private final PageFetcher fetcher;
    private final PageReaders readers;

    public LinkWatchService(StoreRepository storeRepository, ProductRepository productRepository,
                            AutomaticObservationService automaticObservations, WatchlistService watchlistService,
                            PageFetcher fetcher, PageReaders readers) {
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.automaticObservations = automaticObservations;
        this.watchlistService = watchlistService;
        this.fetcher = fetcher;
        this.readers = readers;
    }

    /** targetPrice may be null: then the target is 5% below the price on the page. */
    public WatchItemResponse add(Long userId, String link, BigDecimal targetPrice) {
        String domain = ObservationService.domainOf(link); // also refuses anything that is not a web address
        String pageUrl = withoutParameters(link);
        Optional<Store> known = storeRepository.findByDomain(domain);
        if (known.isPresent() && !known.get().isSupported()) {
            throw new UnsupportedStoreException(); // switched off by the admin (FR-11, FR-38)
        }
        waitBetweenLinks(userId);

        PageProduct read = readProduct(pageUrl, domain);
        Store store = known.orElseGet(() -> storeRepository.save(
                new Store(domain, domain, ObservationService.currencyOrDefault(read.currency()), true)));
        automaticObservations.recordDiscovered(store.getId(), pageUrl, read, Instant.now());
        Product product = productRepository.findByStoreAndStoreSku(store, read.sku())
                .orElseThrow(UnreadablePageException::new);

        BigDecimal target = targetPrice != null ? targetPrice
                : read.price().multiply(DEFAULT_TARGET_FACTOR).setScale(0, RoundingMode.DOWN).max(BigDecimal.ONE);
        return watchlistService.add(userId, product.getId(), target);
    }

    private PageProduct readProduct(String pageUrl, String domain) {
        try {
            FetchedPage page = fetcher.fetchPage(URI.create(pageUrl));
            if (!domain.equals(ObservationService.domainOf(page.uri().toString()))) {
                throw new UnreadablePageException(); // the link led to another shop: never mix up two shops' prices
            }
            return readers.read(page).orElseThrow(UnreadablePageException::new);
        } catch (PageFetchException blockedOrDown) {
            throw new UnreadablePageException();
        }
    }

    /** One link every few seconds per shopper, so the button cannot be used to send many requests to a shop. */
    private void waitBetweenLinks(Long userId) {
        Instant now = Instant.now();
        Instant last = lastLink.get(userId);
        if (last != null && last.isAfter(now.minus(PAUSE_BETWEEN_LINKS))) {
            throw new ValidationException("Please wait a few seconds before adding another link");
        }
        lastLink.put(userId, now);
    }

    /** The page address without "?..." and "#...", as the extension sends it (NFR-03). */
    static String withoutParameters(String link) {
        return link.trim().replaceFirst("[?#].*$", "");
    }
}

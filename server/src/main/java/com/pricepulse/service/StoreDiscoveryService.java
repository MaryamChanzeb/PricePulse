package com.pricepulse.service;

import com.pricepulse.dto.DiscoveryResponse;
import com.pricepulse.exception.PageFetchException;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.model.Store;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.service.AutomaticObservationService.Outcome;
import com.pricepulse.tracker.FetchedPage;
import com.pricepulse.tracker.PageFetcher;
import com.pricepulse.tracker.PageProduct;
import com.pricepulse.tracker.PageReaders;
import com.pricepulse.tracker.TrackerConfig;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A shop seen for the first time: the server reads up to 20 more of its products (pricepulse.tracker.
 * discovery-max-products), so Price Pulse starts building that shop's history at once.
 *
 * Where the product addresses come from: the sitemaps the shop lists in robots.txt, else /sitemap.xml (a sitemap
 * index is followed one level); with no sitemap, the links on the page the shopper opened. Only addresses of the
 * same shop that look like product pages are read, one at a time with a pause, and robots.txt is obeyed.
 */
@Service
public class StoreDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(StoreDiscoveryService.class);
    private static final Pattern PRODUCT_LIKE = Pattern.compile(
            "(?i)(/products?/|/p/|/item/|/dp/|-i\\d+(-s\\d+)?\\.html$|/sample-store/[^/]+\\.html$)");
    private static final int MAX_SITEMAPS = 4;

    private final StoreRepository storeRepository;
    private final AutomaticObservationService automaticObservations;
    private final PageFetcher fetcher;
    private final PageReaders readers;
    private final TrackerConfig config;

    public StoreDiscoveryService(StoreRepository storeRepository, AutomaticObservationService automaticObservations,
                                 PageFetcher fetcher, PageReaders readers, TrackerConfig config) {
        this.storeRepository = storeRepository;
        this.automaticObservations = automaticObservations;
        this.fetcher = fetcher;
        this.readers = readers;
        this.config = config;
    }

    /** After a shopper's first price on a new shop was saved. Background thread. */
    @Async
    @TransactionalEventListener
    public void onStoreAdded(TrackerEvents.StoreAdded event) {
        if (!config.discoveryEnabled()) {
            return;
        }
        try {
            DiscoveryResponse result = discover(event.storeId(), event.firstPageUrl());
            log.info("Store discovery for store {}: {}", event.storeId(), result.message());
        } catch (RuntimeException unexpected) {
            log.warn("Store discovery for store {} failed", event.storeId(), unexpected);
        }
    }

    /**
     * Reads more products of one shop. startUrl: the page the shopper opened, or null to start from the shop's
     * home page (the admin's "discover" button).
     */
    public DiscoveryResponse discover(Long storeId, String startUrl) {
        Store store = storeRepository.findById(storeId).orElseThrow(() -> new ProductNotFoundException("Store not found"));
        URI start;
        try {
            start = URI.create(startUrl != null ? startUrl : homePage(store.getDomain()));
        } catch (IllegalArgumentException badAddress) {
            return new DiscoveryResponse(storeId, 0, 0, 0, "The start address is not valid");
        }
        URI site = URI.create(start.getScheme() + "://" + start.getRawAuthority() + "/");

        List<String> links = productLinks(site, start);
        int max = config.discoveryMaxProducts();
        int read = 0;
        int recorded = 0;
        for (String link : links) {
            if (recorded >= max || read >= max * 2) {
                break; // enough products, or too many pages that were not products
            }
            if (read > 0) {
                pause();
            }
            read++;
            try {
                Optional<PageProduct> product = readers.read(fetcher.fetchPage(URI.create(link)));
                if (product.isPresent()) {
                    Outcome outcome = automaticObservations.recordDiscovered(storeId, link, product.get(), Instant.now());
                    if (outcome == Outcome.RECORDED || outcome == Outcome.FLAGGED) {
                        recorded++;
                    } else if (outcome == Outcome.STORE_DISABLED) {
                        break;
                    }
                }
            } catch (PageFetchException | IllegalArgumentException unreadable) {
                // skip this page, try the next one
            }
        }
        String message = links.isEmpty()
                ? "No product addresses found (no sitemap and no product links)"
                : recorded + " product(s) recorded from " + read + " page(s) read";
        return new DiscoveryResponse(storeId, links.size(), read, recorded, message);
    }

    /** Real shops use https; a local test shop listed in allowed-local-hosts (the Sample Store) uses http. */
    String homePage(String domain) {
        boolean local = config.allowedLocalHosts().stream().anyMatch(allowed -> allowed.equalsIgnoreCase(domain));
        return (local ? "http://" : "https://") + domain + "/";
    }

    /** Product-like addresses of the same shop: sitemaps first, else the links on the start page. */
    List<String> productLinks(URI site, URI start) {
        Set<String> found = new LinkedHashSet<>();
        List<String> sitemaps = new ArrayList<>(fetcher.sitemapsOf(site));
        if (sitemaps.isEmpty()) {
            sitemaps.add(site.resolve("/sitemap.xml").toString());
        }
        int sitemapsRead = 0;
        for (int i = 0; i < sitemaps.size() && sitemapsRead < MAX_SITEMAPS; i++) {
            Optional<Document> xml = readXml(sitemaps.get(i));
            sitemapsRead++;
            if (xml.isEmpty()) {
                continue;
            }
            List<String> children = locs(xml.get(), "sitemap > loc");
            // a sitemap index: product sitemaps first ("sitemap_products_1.xml")
            children.sort((a, b) -> Boolean.compare(!a.toLowerCase(Locale.ROOT).contains("product"),
                    !b.toLowerCase(Locale.ROOT).contains("product")));
            for (String child : children) {
                if (sitemaps.size() < MAX_SITEMAPS * 2 && !sitemaps.contains(child)) {
                    sitemaps.add(child);
                }
            }
            for (String loc : locs(xml.get(), "url > loc")) {
                addIfProduct(found, loc, site, start);
            }
        }
        if (found.isEmpty()) {
            try {
                FetchedPage page = fetcher.fetchPage(start);
                Document html = Jsoup.parse(page.body(), page.uri().toString());
                for (Element link : html.select("a[href]")) {
                    addIfProduct(found, link.absUrl("href"), site, start);
                }
            } catch (PageFetchException unreadable) {
                // no links either: nothing to discover
            }
        }
        return new ArrayList<>(found);
    }

    private Optional<Document> readXml(String address) {
        try {
            URI uri = URI.create(address.trim());
            if (uri.getPath() != null && uri.getPath().endsWith(".gz")) {
                return Optional.empty(); // compressed sitemaps are not read
            }
            FetchedPage page = fetcher.fetchPage(uri);
            return Optional.of(Jsoup.parse(page.body(), page.uri().toString(), Parser.xmlParser()));
        } catch (PageFetchException | IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }

    private static List<String> locs(Document xml, String selector) {
        List<String> result = new ArrayList<>();
        for (Element loc : xml.select(selector)) {
            String text = loc.text().trim();
            if (!text.isEmpty()) {
                result.add(text);
            }
        }
        return result;
    }

    /** Same shop (www. ignored), not the page the shopper is on, no "#part", and looks like a product page. */
    private static void addIfProduct(Set<String> found, String address, URI site, URI start) {
        URI uri;
        try {
            uri = URI.create(address.trim());
        } catch (IllegalArgumentException notAnAddress) {
            return;
        }
        if (uri.getHost() == null || uri.getRawFragment() != null
                || !sameShop(uri, site) || uri.getPath() == null || !PRODUCT_LIKE.matcher(uri.getPath()).find()) {
            return;
        }
        String clean = uri.toString();
        if (!clean.equals(start.toString())) {
            found.add(clean);
        }
    }

    private static boolean sameShop(URI a, URI b) {
        return hostOf(a).equals(hostOf(b)) && a.getPort() == b.getPort();
    }

    private static String hostOf(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.startsWith("www.") ? host.substring(4) : host;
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
}

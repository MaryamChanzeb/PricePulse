package com.pricepulse.service;

import com.pricepulse.dto.ObservationRequest;
import com.pricepulse.dto.ObservationResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.NotLoggedInException;
import com.pricepulse.exception.PriceValidationException;
import com.pricepulse.exception.UnsupportedStoreException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.model.User;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.UserRepository;
import com.pricepulse.rules.Prices;
import com.pricepulse.rules.RuleConfig;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

/**
 * Records a price the extension saw (FR-07, FR-10 to FR-14) and returns the verdict (FR-15 to FR-23).
 *
 * REFACTORING (slice Z8, docs/refactoring.md): this logic used to be one long method inside
 * ObservationController. It now lives in the service layer, split into small methods that each do one job
 * (SDS 3.2, Figure 5: record, validate, isDuplicate, isOutlier). The behaviour did not change: the same tests pass.
 */
@Service
public class ObservationService {

    private final UserRepository userRepository;
    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final DiscountAnalysisService discountAnalysisService;
    private final WatchlistService watchlistService;
    private final ProductService productService;
    private final RuleConfig rules;
    private final ApplicationEventPublisher events;

    public ObservationService(UserRepository userRepository, StoreRepository storeRepository,
                              ProductRepository productRepository, PriceObservationRepository observationRepository,
                              DiscountVerdictRepository verdictRepository, DiscountAnalysisService discountAnalysisService,
                              WatchlistService watchlistService, ProductService productService, RuleConfig rules,
                              ApplicationEventPublisher events) {
        this.events = events;
        this.userRepository = userRepository;
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.discountAnalysisService = discountAnalysisService;
        this.watchlistService = watchlistService;
        this.productService = productService;
        this.rules = rules;
    }

    /** The checked, cleaned values of one request. */
    record ValidObservation(String url, String sku, String title, String imageUrl,
                            BigDecimal price, BigDecimal claimedOriginalPrice, boolean discountBadgeShown) {
    }

    /**
     * Where the price was read. PAGE: a product page. CARD: a product card in a shop's grid (passive tracking); the same
     * checks apply, but no Internet Archive lookup is started and the answer carries the plain verdict, so a grid of
     * 40 cards stays cheap.
     */
    public enum Origin { PAGE, CARD }

    /** The whole flow of SDS 4, Figure 6. Each step is one small method below. */
    @Transactional
    public ObservationResponse record(Long userId, ObservationRequest request) {
        return record(userId, request, Origin.PAGE);
    }

    @Transactional
    public ObservationResponse record(Long userId, ObservationRequest request, Origin origin) {
        User user = userRepository.findById(userId).orElseThrow(NotLoggedInException::new);
        ValidObservation input = validate(request);
        Store store = findSupportedStore(input.url(), request.currency());
        Product product = findOrCreateProduct(store, input);
        Instant now = Instant.now();

        Optional<PriceObservation> recent = findDuplicate(product, user, now);
        if (recent.isPresent()) {
            return new ObservationResponse(recent.get().getId(), product.getId(), product.getTitle(),
                    recent.get().getStatus(), true,
                    "You already recorded this product in the last " + rules.duplicateWindowHours() + " hours",
                    details(latestVerdict(product), product, origin));
        }

        BigDecimal previousPrice = observationRepository
                .findFirstByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED)
                .map(PriceObservation::getPrice)
                .orElse(null);
        PriceObservation observation = new PriceObservation(product, user, input.price(),
                input.claimedOriginalPrice(), input.discountBadgeShown(), now);
        if (isOutlier(previousPrice, input.price())) {
            observation.markFlagged();
        }
        PriceObservation saved = observationRepository.save(observation);

        if (!saved.isAccepted()) {
            return new ObservationResponse(saved.getId(), product.getId(), product.getTitle(), saved.getStatus(), false,
                    "This price changed by more than " + rules.flagChangePercent() + "% and is held for review",
                    details(latestVerdict(product), product, origin));
        }
        // Only an accepted observation may update the product's title, link and image (bug B5):
        // a suspicious, flagged request must not be able to rename a product for everybody.
        product.refreshDetails(input.title(), input.url(), input.imageUrl());
        if (origin == Origin.PAGE && !product.isArchiveChecked()
                && observationRepository.countByProductAndStatus(product, ObservationStatus.ACCEPTED) < rules.archiveBelowPrices()) {
            // too little history: look for older prices in the Internet Archive, after this answer is saved
            events.publishEvent(new TrackerEvents.HistoryNeeded(product.getId()));
        }
        Verdict previousVerdict = latestVerdict(product).verdict();
        boolean wasStillTracking = previousVerdict == Verdict.NOT_ENOUGH_DATA;
        VerdictResponse verdict = VerdictResponse.from(discountAnalysisService.analyse(saved));
        watchlistService.checkAlerts(product, previousPrice, saved.getPrice());
        if (wasStillTracking && verdict.verdict() != Verdict.NOT_ENOUGH_DATA) {
            watchlistService.notifyHistoryReady(product, verdict.verdict()); // "Watch Price & Track": history is ready
        } else if (WatchlistService.outcomeChanged(previousVerdict, verdict.verdict())) {
            watchlistService.notifyVerdictChanged(product, previousVerdict, verdict.verdict()); // e.g. Genuine -> Inflated
        }
        return new ObservationResponse(saved.getId(), product.getId(), product.getTitle(), saved.getStatus(), false,
                "Price recorded", details(verdict, product, origin));
    }

    private VerdictResponse details(VerdictResponse verdict, Product product, Origin origin) {
        return origin == Origin.PAGE ? productService.withDetails(verdict, product) : verdict;
    }

    // ---------- validation (FR-07, FR-10) ----------

    ValidObservation validate(ObservationRequest request) {
        if (request == null) {
            throw new ValidationException("Observation data is required");
        }
        String url = required(request.url(), "Page address is required");
        String sku = required(request.sku(), "Product SKU is required");
        String title = required(request.title(), "Product title is required");
        if (sku.length() > 100) {
            throw new ValidationException("Product SKU is too long");
        }
        BigDecimal price = parsePrice(request.price());
        BigDecimal claimed = isBlank(request.claimedOriginalPrice()) ? null : parsePrice(request.claimedOriginalPrice());
        if (claimed != null && claimed.compareTo(price) <= 0) {
            claimed = null; // a "was" price that is not higher than the price is not a discount claim
        }
        String imageUrl = isBlank(request.imageUrl()) ? null : truncate(request.imageUrl().trim(), 1000);
        return new ValidObservation(truncate(url, 1000), sku, truncate(title, 500), imageUrl, price, claimed,
                Boolean.TRUE.equals(request.discountBadgeShown()));
    }

    BigDecimal parsePrice(String text) {
        if (isBlank(text)) {
            throw new PriceValidationException();
        }
        BigDecimal value;
        try {
            value = new BigDecimal(text.trim());
        } catch (NumberFormatException notANumber) {
            throw new PriceValidationException();
        }
        if (value.signum() <= 0 || value.compareTo(rules.maxPrice()) > 0) {
            throw new PriceValidationException();
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    // ---------- store and product (FR-11, FR-14) ----------

    /**
     * FR-11 (changed in Assignment 4 for any-shop support): the extension works on any shop the shopper turned on, so a shop
     * seen for the first time is added to the store list automatically. A store an Admin DISABLED is still refused.
     */
    private Store findSupportedStore(String pageUrl, String pageCurrency) {
        String domain = domainOf(pageUrl);
        Optional<Store> known = storeRepository.findByDomain(domain);
        if (known.isEmpty()) {
            Store added = storeRepository.save(new Store(domain, domain, currencyOrDefault(pageCurrency), true));
            // a new shop: read more of its products in the background, after this answer is saved
            events.publishEvent(new TrackerEvents.StoreAdded(added.getId(), pageUrl.trim()));
            return added;
        }
        if (!known.get().isSupported()) {
            throw new UnsupportedStoreException();
        }
        return known.get();
    }

    /** "https://www.daraz.pk/products/x.html" -> "daraz.pk"; "http://localhost:8080/sample-store/a.html" -> "localhost:8080" */
    static String domainOf(String pageUrl) {
        URI uri;
        try {
            uri = URI.create(pageUrl.trim());
        } catch (IllegalArgumentException badAddress) {
            throw new ValidationException("Invalid page address");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host == null || scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new ValidationException("Invalid page address");
        }
        if (uri.getPath() != null && uri.getPath().startsWith(SampleStoreCatalog.PATH)) {
            return Store.SAMPLE_DOMAIN; // the Sample Store is its own shop, apart from the other pages of this server
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        return uri.getPort() == -1 ? host : host + ":" + uri.getPort();
    }

    private Product findOrCreateProduct(Store store, ValidObservation input) {
        Optional<Product> existing = productRepository.findByStoreAndStoreSku(store, input.sku());
        if (existing.isPresent()) {
            return existing.get();
        }
        if (input.sku().startsWith(Product.PLACEHOLDER_SKU_PREFIX)) {
            // a product card without a SKU: the product may already be known from its own page
            Optional<Product> samePage = productRepository.findFirstByStoreAndUrlOrderByIdAsc(store, input.url());
            if (samePage.isPresent()) {
                return samePage.get();
            }
        } else {
            // a product page with a real SKU: the product may have been created earlier from its card
            Optional<Product> fromCard = productRepository.findByStoreAndStoreSku(store, placeholderSku(input.url()));
            if (fromCard.isPresent() && fromCard.get().adoptSku(input.sku())) {
                return fromCard.get();
            }
        }
        return productRepository.save(new Product(store, input.sku(), input.title(), input.url(), input.imageUrl()));
    }

    /** "https://shop.pk/products/blue-shirt/" -> "page:/products/blue-shirt" (as StructuredDataPageReader.sku) */
    static String placeholderSku(String pageUrl) {
        String path;
        try {
            path = URI.create(pageUrl.trim()).getPath();
        } catch (IllegalArgumentException badAddress) {
            throw new ValidationException("Invalid page address");
        }
        // Shopify links a card as /collections/<name>/products/<handle>; the product page itself is /products/<handle>
        path = path == null ? "" : path.replaceAll("/+$", "").replaceFirst("^/collections/[^/]+(?=/products/)", "");
        if (path.isEmpty()) {
            throw new ValidationException("Invalid page address");
        }
        String sku = Product.PLACEHOLDER_SKU_PREFIX + path;
        return sku.length() <= 100 ? sku : sku.substring(0, 100);
    }

    // ---------- duplicate and outlier rules (FR-12, FR-13) ----------

    private Optional<PriceObservation> findDuplicate(Product product, User user, Instant now) {
        Instant windowStart = now.minus(Duration.ofHours(rules.duplicateWindowHours()));
        return observationRepository.findFirstByProductAndUserAndObservedAtAfterOrderByObservedAtDesc(product, user, windowStart);
    }

    /** change% > limit  <=>  |new - last| * 100 > last * limit   (exact: no division, no rounding - bug B2) */
    boolean isOutlier(BigDecimal lastAcceptedPrice, BigDecimal newPrice) {
        // the first price of a product cannot be compared with anything: never an outlier
        return Prices.changedMoreThan(lastAcceptedPrice, newPrice, rules.flagChangePercent());
    }

    private VerdictResponse latestVerdict(Product product) {
        return verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(VerdictResponse::from)
                .orElse(VerdictResponse.notAnalysedYet(product.getId()));
    }

    /** The currency the page showed, if it is a 3-letter code such as USD; otherwise PKR (the stores of SRS 1.2). */
    static String currencyOrDefault(String currency) {
        if (currency != null && currency.trim().matches("[A-Za-z]{3}")) {
            return currency.trim().toUpperCase(Locale.ROOT);
        }
        return "PKR";
    }

    // ---------- small helpers ----------

    private static String required(String value, String message) {
        if (isBlank(value)) {
            throw new ValidationException(message);
        }
        return value.trim();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}

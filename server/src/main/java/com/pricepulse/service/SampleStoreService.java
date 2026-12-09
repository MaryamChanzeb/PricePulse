package com.pricepulse.service;

import com.pricepulse.dto.SampleProductResponse;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationSource;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.model.WatchItem;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.NotificationRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.WatchItemRepository;
import com.pricepulse.rules.PricePoint;
import com.pricepulse.rules.Prices;
import com.pricepulse.rules.RuleConfig;
import com.pricepulse.rules.SaleStory;
import com.pricepulse.service.SampleStoreCatalog.Item;
import com.pricepulse.tracker.PageProduct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The Sample Store's prices: its three weeks of regular history, the price rise and sale an admin can play live, and the
 * reset. It has its own store row (Store.SAMPLE_DOMAIN) and no tables of its own: what the shop charges now is simply
 * the newest price without a shopper. Every change goes through AutomaticObservationService, so the verdict, the sale
 * story and the watch alerts come from the same code as for a real shop.
 */
@Service
public class SampleStoreService {

    public static final String REGULAR = "REGULAR";
    public static final String RAISED = "RAISED";
    public static final String SALE = "SALE";

    /** The regular price was "seen" this many days before the history is made. */
    static final int[] HISTORY_DAYS = {21, 18, 16, 13, 10, 7, 4, 1};

    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final NotificationRepository notificationRepository;
    private final WatchItemRepository watchItemRepository;
    private final DiscountAnalysisService analysisService;
    private final AutomaticObservationService automaticObservations;
    private final RuleConfig rules;
    private final String appUrl;

    public SampleStoreService(StoreRepository storeRepository, ProductRepository productRepository,
                              PriceObservationRepository observationRepository, DiscountVerdictRepository verdictRepository,
                              NotificationRepository notificationRepository, WatchItemRepository watchItemRepository,
                              DiscountAnalysisService analysisService, AutomaticObservationService automaticObservations,
                              RuleConfig rules, @Value("${pricepulse.app-url:http://localhost:8080}") String appUrl) {
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.notificationRepository = notificationRepository;
        this.watchItemRepository = watchItemRepository;
        this.analysisService = analysisService;
        this.automaticObservations = automaticObservations;
        this.rules = rules;
        this.appUrl = appUrl.replaceAll("/+$", "");
    }

    // ---------- history ----------

    /** Adds the store, its products and their history where they are missing. @return how many products got a history */
    @Transactional
    public int seedMissing(Instant now) {
        Store store = storeRepository.findByDomain(Store.SAMPLE_DOMAIN).orElseGet(() -> storeRepository.save(
                new Store(SampleStoreCatalog.STORE_NAME, Store.SAMPLE_DOMAIN, "PKR", true)));
        int seeded = 0;
        for (Item item : SampleStoreCatalog.ITEMS) {
            Product product = productRepository.findByStoreAndStoreSku(store, item.sku()).orElseGet(() ->
                    productRepository.save(new Product(store, item.sku(), item.title(),
                            appUrl + SampleStoreCatalog.PATH + item.sku() + ".html", item.photo())));
            product.refreshDetails(item.title(), null, item.photo()); // products made by an older version had a drawing
            if (shopPrice(product).isEmpty()) {
                addHistory(product, item, now);
                seeded++;
            }
        }
        return seeded;
    }

    /**
     * Back to three weeks of regular prices up to today. Removes ONLY the Sample Store's prices, verdicts and
     * notifications; watchlist entries stay, with their alerts switched on again.
     */
    @Transactional
    public void reset(Instant now) {
        Optional<Store> store = storeRepository.findByDomain(Store.SAMPLE_DOMAIN);
        if (store.isPresent()) {
            Long storeId = store.get().getId();
            notificationRepository.deleteOfStore(storeId);
            verdictRepository.deleteOfStore(storeId);
            observationRepository.deleteOfStore(storeId);
        }
        seedMissing(now);
        for (Product product : products()) {
            watchItemRepository.findByProduct(product).forEach(WatchItem::arm);
        }
    }

    private void addHistory(Product product, Item item, Instant now) {
        List<PriceObservation> history = new ArrayList<>();
        for (int days : HISTORY_DAYS) {
            history.add(PriceObservation.collected(product, ObservationSource.TRACKER, item.regular(), null, false,
                    now.minus(Duration.ofDays(days))));
        }
        observationRepository.saveAll(history);
        product.markArchiveChecked(now); // never look for this shop in the Internet Archive
        analysisService.reanalyseLatest(product);
    }

    // ---------- the admin's two steps ----------

    /** Step 1: raise the price. @param sku null = every product that is at its regular price */
    @Transactional
    public void raise(String sku, BigDecimal price, Instant now) {
        for (Product product : choose(sku, price, Set.of(REGULAR), "already raised or on sale")) {
            BigDecimal current = currentPrice(product);
            BigDecimal raised = price == null ? item(product).raised() : price;
            if (raised.compareTo(current) <= 0) {
                throw new ValidationException("The raised price must be above " + Prices.rs(current));
            }
            record(product, raised, null, now);
        }
    }

    /**
     * Step 2: start the sale. A fake discount crosses out the raised price; a genuine one crosses out the regular price.
     *
     * @param sku        null = every product that is not on sale yet
     * @param raiseFirst also do step 1, with the prepared price, for products still at their regular price
     */
    @Transactional
    public void startSale(String sku, boolean genuine, BigDecimal price, boolean raiseFirst, Instant now) {
        for (Product product : choose(sku, price, Set.of(REGULAR, RAISED), "already on sale")) {
            Item item = item(product);
            if (raiseFirst && stage(product).equals(REGULAR)) {
                record(product, item.raised(), null, now.minusSeconds(1)); // just before the sale
            }
            // fake: the price on the shelf after step 1; without step 1 a "was" price nobody ever paid
            BigDecimal was = genuine ? item.regular() : stage(product).equals(RAISED) ? currentPrice(product) : item.raised();
            BigDecimal sale = price != null ? price : genuine ? item.genuineSale() : item.fakeSale();
            if (sale.compareTo(was) >= 0) {
                throw new ValidationException("The sale price must be below the crossed-out price " + Prices.rs(was));
            }
            record(product, sale, was, now);
        }
    }

    private List<Product> choose(String sku, BigDecimal price, Set<String> stages, String otherwise) {
        if (sku == null || sku.isBlank()) {
            if (price != null) {
                throw new ValidationException("Choose one product to use your own price");
            }
            List<Product> ready = products().stream().filter(product -> stages.contains(stage(product))).toList();
            if (ready.isEmpty()) {
                throw new ValidationException("Every product is " + otherwise + ". Reset the store to start again.");
            }
            return ready;
        }
        if (price != null && (price.signum() <= 0 || price.compareTo(rules.maxPrice()) > 0)) {
            throw new ValidationException("Enter a valid price");
        }
        Product product = storeRepository.findByDomain(Store.SAMPLE_DOMAIN)
                .filter(store -> SampleStoreCatalog.find(sku).isPresent())
                .flatMap(store -> productRepository.findByStoreAndStoreSku(store, sku))
                .orElseThrow(() -> new ValidationException("This product is not in the Sample Store"));
        if (!stages.contains(stage(product))) {
            throw new ValidationException(item(product).title() + " is " + otherwise + ". Reset the store to start again.");
        }
        return List.of(product);
    }

    private void record(Product product, BigDecimal price, BigDecimal was, Instant now) {
        BigDecimal last = observationRepository
                .findFirstByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED)
                .map(PriceObservation::getPrice).orElse(null);
        if (Prices.changedMoreThan(last, price, rules.flagChangePercent())) {
            throw new ValidationException("A change of more than " + rules.flagChangePercent()
                    + "% would be held for review (FR-13). Choose a price closer to " + Prices.rs(last));
        }
        automaticObservations.recordSampleStore(product, new PageProduct(product.getStoreSku(), item(product).title(),
                product.getImageUrl(), price, was, was != null, "PKR"), now);
    }

    // ---------- what the shop shows ----------

    /** Every product in catalog order. Empty until the history was added. */
    @Transactional(readOnly = true)
    public List<SampleProductResponse> load() {
        List<SampleProductResponse> result = new ArrayList<>();
        for (Product product : products()) {
            Item item = item(product);
            PriceObservation now = shopPrice(product).orElse(null);
            if (now == null) {
                continue;
            }
            BigDecimal was = now.getClaimedOriginalPrice();
            Integer off = was == null ? null
                    : Prices.percentBelow(was, now.getPrice()).setScale(0, RoundingMode.HALF_UP).intValue();
            List<PricePoint> history = observationRepository
                    .findByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED)
                    .stream().map(PricePoint::from).toList();
            Verdict verdict = verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                    .map(DiscountVerdict::getVerdict).orElse(Verdict.NOT_ENOUGH_DATA);
            result.add(new SampleProductResponse(product.getId(), item.sku(), item.title(), item.category(),
                    item.description(), SampleStoreCatalog.PATH + item.sku() + ".html", item.photo(), imageOf(item), item.regular(),
                    now.getPrice(), was, off, stage(item, now), verdict, SaleStory.of(history, rules).orElse(null)));
        }
        return result;
    }

    private List<Product> products() {
        Optional<Store> store = storeRepository.findByDomain(Store.SAMPLE_DOMAIN);
        if (store.isEmpty()) {
            return List.of();
        }
        List<Product> result = new ArrayList<>();
        for (Item item : SampleStoreCatalog.ITEMS) {
            productRepository.findByStoreAndStoreSku(store.get(), item.sku()).ifPresent(result::add);
        }
        return result;
    }

    /** What the shop charges: its newest price without a shopper, so a shopper's extension can never change the shop. */
    private Optional<PriceObservation> shopPrice(Product product) {
        return observationRepository.findFirstByProductAndUserIsNullAndStatusOrderByObservedAtDesc(product,
                ObservationStatus.ACCEPTED);
    }

    private BigDecimal currentPrice(Product product) {
        return shopPrice(product).map(PriceObservation::getPrice).orElse(item(product).regular());
    }

    private String stage(Product product) {
        return stage(item(product), shopPrice(product).orElse(null));
    }

    private static String stage(Item item, PriceObservation now) {
        if (now != null && now.getClaimedOriginalPrice() != null) {
            return SALE;
        }
        return now != null && now.getPrice().compareTo(item.regular()) > 0 ? RAISED : REGULAR;
    }

    private static Item item(Product product) {
        return SampleStoreCatalog.find(product.getStoreSku()).orElseThrow();
    }

    private static String imageOf(Item item) {
        return SampleStoreCatalog.PATH + "img/" + item.sku() + ".svg";
    }
}

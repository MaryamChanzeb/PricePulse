package com.pricepulse.service;

import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationSource;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Store;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.rules.Prices;
import com.pricepulse.rules.RuleConfig;
import com.pricepulse.tracker.PageProduct;
import com.pricepulse.tracker.TrackerConfig;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Saves the prices the SERVER collects itself (source TRACKER or ARCHIVE), with the same checks as a shopper's
 * price: the outlier rule (FR-13), the analysis and verdict (FR-15 to FR-23) and the watch alerts (FR-28, FR-29).
 *
 * Every public method is one short database transaction. The slow part, reading other websites, happens in the
 * calling services BEFORE these methods, so no database connection is held while waiting for a shop.
 */
@Service
public class AutomaticObservationService {

    /** A product page the tracker should read again. */
    public record TrackTarget(Long productId, String url, String storeSku, String title) {
    }

    /** One price read from an Internet Archive copy, with the copy's own date. */
    public record ArchivedPrice(Instant observedAt, PageProduct product) {
    }

    public enum Outcome { RECORDED, FLAGGED, ALREADY_RECENT, OTHER_PRODUCT, STORE_DISABLED }

    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final DiscountAnalysisService discountAnalysisService;
    private final WatchlistService watchlistService;
    private final RuleConfig rules;
    private final TrackerConfig tracker;

    public AutomaticObservationService(StoreRepository storeRepository, ProductRepository productRepository,
                                       PriceObservationRepository observationRepository,
                                       DiscountVerdictRepository verdictRepository,
                                       DiscountAnalysisService discountAnalysisService,
                                       WatchlistService watchlistService, RuleConfig rules, TrackerConfig tracker) {
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.discountAnalysisService = discountAnalysisService;
        this.watchlistService = watchlistService;
        this.rules = rules;
        this.tracker = tracker;
    }

    // ---------- scheduled tracker ----------

    /**
     * The pages to read in one run. Watched products first (every run), then every product shoppers have seen
     * (about once a day, longest-waiting first): nobody has to press Watch. At most maxPerStorePerRun pages of one
     * shop, and the shops take turns, so no shop gets many requests in a row.
     */
    @Transactional(readOnly = true)
    public List<TrackTarget> targetsToTrack(Instant now, int limit) {
        PageRequest candidates = PageRequest.of(0, limit * 3); // more than needed: one shop may fill the first ones
        List<Long> ids = new ArrayList<>(productRepository.findWatchedIdsToTrack(
                now.minus(Duration.ofHours(tracker.retryAfterHours())), candidates));
        ids.addAll(productRepository.findSeenIdsToTrack(now.minus(Duration.ofDays(tracker.recentDays())),
                now.minus(Duration.ofHours(tracker.unwatchedEveryHours())), candidates));
        Map<Long, Product> byId = new HashMap<>();
        for (Product product : productRepository.findAllById(ids)) {
            byId.put(product.getId(), product);
        }
        Map<Long, Deque<TrackTarget>> perStore = new LinkedHashMap<>();
        int chosen = 0;
        for (Long id : ids) { // keep the order of the two queries
            Product product = byId.get(id);
            if (product == null || chosen == limit) {
                continue;
            }
            Deque<TrackTarget> ofStore = perStore.computeIfAbsent(product.getStore().getId(), store -> new ArrayDeque<>());
            if (ofStore.size() < tracker.maxPerStorePerRun()) {
                ofStore.add(new TrackTarget(id, product.getUrl(), product.getStoreSku(), product.getTitle()));
                chosen++;
            }
        }
        List<TrackTarget> targets = new ArrayList<>();
        while (targets.size() < chosen) {
            for (Deque<TrackTarget> ofStore : perStore.values()) {
                if (!ofStore.isEmpty()) {
                    targets.add(ofStore.poll());
                }
            }
        }
        return targets;
    }

    /** The page could not be read: remember the try, so the page is not retried at once. */
    @Transactional
    public void markTracked(Long productId, Instant now) {
        productRepository.findById(productId).ifPresent(product -> product.markTracked(now));
    }

    /** Records the price the tracker read from a product's page. */
    @Transactional
    public Outcome recordTracked(Long productId, PageProduct read, Instant now) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ProductNotFoundException("Product not found"));
        product.markTracked(now);
        if (!product.getStore().isSupported()) {
            return Outcome.STORE_DISABLED;
        }
        if (!product.getStoreSku().equals(read.sku()) && !adoptedSku(product, read.sku())) {
            return Outcome.OTHER_PRODUCT; // the address now shows another product (moved or replaced): keep apart
        }
        Instant windowStart = now.minus(Duration.ofHours(rules.duplicateWindowHours()));
        if (observationRepository.existsByProductAndSourceAndObservedAtAfter(product, ObservationSource.TRACKER, windowStart)) {
            return Outcome.ALREADY_RECENT;
        }
        return save(product, ObservationSource.TRACKER, read, now);
    }

    /** A price the Sample Store set itself (SampleStoreService): saved at once, however recent the last one is. */
    @Transactional
    public Outcome recordSampleStore(Product product, PageProduct set, Instant now) {
        if (!product.getStore().isSampleStore()) {
            throw new IllegalArgumentException("Only for the Sample Store");
        }
        return save(product, ObservationSource.TRACKER, set, now);
    }

    // ---------- store discovery ----------

    /** A product found through a new shop's sitemap: created if new (FR-14), then its price recorded. */
    @Transactional
    public Outcome recordDiscovered(Long storeId, String pageUrl, PageProduct read, Instant now) {
        Store store = storeRepository.findById(storeId).orElseThrow(() -> new ProductNotFoundException("Store not found"));
        if (!store.isSupported()) {
            return Outcome.STORE_DISABLED;
        }
        Product product = productRepository.findByStoreAndStoreSku(store, read.sku())
                .orElseGet(() -> productRepository.save(
                        new Product(store, read.sku(), read.title(), pageUrl, read.imageUrl())));
        product.markTracked(now);
        Instant windowStart = now.minus(Duration.ofHours(rules.duplicateWindowHours()));
        if (observationRepository.existsByProductAndSourceAndObservedAtAfter(product, ObservationSource.TRACKER, windowStart)) {
            return Outcome.ALREADY_RECENT;
        }
        return save(product, ObservationSource.TRACKER, read, now);
    }

    // ---------- Internet Archive ----------

    /**
     * Should the Internet Archive be asked about this product? Only while it has fewer than 3 accepted prices,
     * and automatically only once per product. force = an admin asked: ask again.
     * Marks the product as checked, so two visits at the same moment do not both ask.
     */
    @Transactional
    public Optional<TrackTarget> claimArchiveLookup(Long productId, boolean force, Instant now) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ProductNotFoundException("Product not found"));
        long accepted = observationRepository.countByProductAndStatus(product, ObservationStatus.ACCEPTED);
        if (!force && (product.isArchiveChecked() || accepted >= rules.archiveBelowPrices())) {
            return Optional.empty();
        }
        product.markArchiveChecked(now);
        return Optional.of(new TrackTarget(product.getId(), product.getUrl(), product.getStoreSku(), product.getTitle()));
    }

    /**
     * Adds the prices read from archived copies, each with the copy's date, then works out the verdict again.
     * A copy of another product, a date already in the history or a date in the future is skipped.
     * @return how many prices were added (accepted or held for review)
     */
    @Transactional
    public int recordArchived(Long productId, List<ArchivedPrice> prices, Instant now) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ProductNotFoundException("Product not found"));
        boolean wasStillTracking = latestVerdict(product) == Verdict.NOT_ENOUGH_DATA;
        int added = 0;
        boolean anyAccepted = false;
        for (ArchivedPrice archived : prices) {
            PageProduct read = archived.product();
            if (!product.getStoreSku().equals(read.sku()) || archived.observedAt().isAfter(now)
                    || observationRepository.existsByProductAndObservedAt(product, archived.observedAt())) {
                continue;
            }
            BigDecimal last = lastAcceptedPrice(product);
            PriceObservation observation = PriceObservation.collected(product, ObservationSource.ARCHIVE, read.price(),
                    read.claimedOriginalPrice(), read.discountBadgeShown(), archived.observedAt());
            if (Prices.changedMoreThan(last, read.price(), rules.flagChangePercent())) {
                observation.markFlagged(); // held for the admin like any suspicious price (FR-13)
            }
            anyAccepted |= observationRepository.save(observation).isAccepted();
            added++;
        }
        if (anyAccepted) {
            Verdict newVerdict = discountAnalysisService.reanalyseLatest(product)
                    .map(DiscountVerdict::getVerdict)
                    .orElse(Verdict.NOT_ENOUGH_DATA);
            if (wasStillTracking && newVerdict != Verdict.NOT_ENOUGH_DATA) {
                watchlistService.notifyHistoryReady(product, newVerdict); // "Watch Price & Track": history is ready
            }
        }
        return added;
    }

    /**
     * Works out the verdict of a product again from the history it has now (admin button). A verdict normally
     * changes only when a new price arrives; this is for when the history changed in another way, for example
     * after approving a flagged price or after loading test history. Watchers get the "history is ready"
     * notification when this gives the product its first real verdict.
     * @return the new verdict, or empty when the product has no accepted price yet
     */
    @Transactional
    public Optional<VerdictResponse> reanalyse(Long productId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ProductNotFoundException("Product not found"));
        Verdict previousVerdict = latestVerdict(product);
        boolean wasStillTracking = previousVerdict == Verdict.NOT_ENOUGH_DATA;
        Optional<DiscountVerdict> verdict = discountAnalysisService.reanalyseLatest(product);
        verdict.filter(newVerdict -> wasStillTracking && newVerdict.getVerdict() != Verdict.NOT_ENOUGH_DATA)
                .ifPresent(newVerdict -> watchlistService.notifyHistoryReady(product, newVerdict.getVerdict()));
        verdict.filter(newVerdict -> WatchlistService.outcomeChanged(previousVerdict, newVerdict.getVerdict()))
                .ifPresent(newVerdict -> watchlistService.notifyVerdictChanged(product, previousVerdict, newVerdict.getVerdict()));
        return verdict.map(VerdictResponse::from);
    }

    // ---------- shared ----------

    /** A product first seen on a product card gets the real SKU its page shows, if no other product has it. */
    private boolean adoptedSku(Product product, String realSku) {
        return product.hasPlaceholderSku() && realSku != null
                && productRepository.findByStoreAndStoreSku(product.getStore(), realSku).isEmpty()
                && product.adoptSku(realSku);
    }

    /** Same steps as a shopper's accepted price in ObservationService.record(), without the shopper. */
    private Outcome save(Product product, ObservationSource source, PageProduct read, Instant observedAt) {
        BigDecimal previous = lastAcceptedPrice(product);
        PriceObservation observation = PriceObservation.collected(product, source, read.price(),
                read.claimedOriginalPrice(), read.discountBadgeShown(), observedAt);
        if (Prices.changedMoreThan(previous, read.price(), rules.flagChangePercent())) {
            observation.markFlagged();
        }
        PriceObservation saved = observationRepository.save(observation);
        if (!saved.isAccepted()) {
            return Outcome.FLAGGED;
        }
        Verdict previousVerdict = latestVerdict(product);
        boolean wasStillTracking = previousVerdict == Verdict.NOT_ENOUGH_DATA;
        VerdictResponse verdict = VerdictResponse.from(discountAnalysisService.analyse(saved));
        watchlistService.checkAlerts(product, previous, saved.getPrice()); // alerts without anyone visiting the page
        if (wasStillTracking && verdict.verdict() != Verdict.NOT_ENOUGH_DATA) {
            watchlistService.notifyHistoryReady(product, verdict.verdict());
        } else if (WatchlistService.outcomeChanged(previousVerdict, verdict.verdict())) {
            watchlistService.notifyVerdictChanged(product, previousVerdict, verdict.verdict());
        }
        return Outcome.RECORDED;
    }

    private BigDecimal lastAcceptedPrice(Product product) {
        return observationRepository.findFirstByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED)
                .map(PriceObservation::getPrice)
                .orElse(null);
    }

    private Verdict latestVerdict(Product product) {
        return verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(DiscountVerdict::getVerdict)
                .orElse(Verdict.NOT_ENOUGH_DATA);
    }
}

package com.pricepulse.service;

import com.pricepulse.dto.ComparisonResponse;
import com.pricepulse.dto.EarlyTrackingResponse;
import com.pricepulse.dto.ProductHistoryResponse;
import com.pricepulse.dto.ProductSummaryResponse;
import com.pricepulse.dto.TrackedPriceResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.rules.ConfidenceFinding;
import com.pricepulse.rules.EarlyDiscountCheck;
import com.pricepulse.rules.EarlyFinding;
import com.pricepulse.rules.PricePoint;
import com.pricepulse.rules.RuleConfig;
import com.pricepulse.rules.SaleStory;
import com.pricepulse.rules.VerdictConfidence;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Read-only product information for the dashboard and the popup (FR-21, FR-34, cross-store comparison). */
@Service
@Transactional(readOnly = true)
public class ProductService {

    /** Two titles count as the same product when at least this share of their words match. */
    static final int MIN_SIMILARITY_PERCENT = 50;
    private static final int MAX_COMPARISONS = 5;
    private static final Set<String> FILLER_WORDS = Set.of("the", "and", "for", "with", "new", "pack", "of", "in",
            "a", "an", "by", "to", "pk", "pakistan", "original", "official", "sale", "best", "price");

    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final EarlyDiscountCheck earlyCheck;
    private final VerdictConfidence confidence;
    private final RuleConfig config;

    public ProductService(ProductRepository productRepository, PriceObservationRepository observationRepository,
                          DiscountVerdictRepository verdictRepository, EarlyDiscountCheck earlyCheck,
                          VerdictConfidence confidence, RuleConfig config) {
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.earlyCheck = earlyCheck;
        this.confidence = confidence;
        this.config = config;
    }

    /** GET /api/products/{id}/verdict */
    public VerdictResponse latestVerdict(Long productId) {
        Product product = find(productId);
        VerdictResponse latest = verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(VerdictResponse::from)
                .orElse(VerdictResponse.notAnalysedYet(product.getId()));
        return withDetails(latest, product);
    }

    /**
     * Everything the popup and the product page show under a verdict: the cold-start details (NOT_ENOUGH_DATA only)
     * the confidence (HIGH / MEDIUM / EARLY, VerdictConfidence) and the price before the current sale (SaleStory).
     */
    @Transactional
    public VerdictResponse withDetails(VerdictResponse verdict, Product product) {
        if (verdict == null) {
            return null;
        }
        VerdictResponse detailed = withEarlyTracking(verdict, product);
        List<PriceObservation> accepted = observationRepository
                .findByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED);
        long historyDays = accepted.isEmpty() ? 0
                : Math.max(0, Duration.between(accepted.get(accepted.size() - 1).getObservedAt(), Instant.now()).toDays());
        BigDecimal current = accepted.isEmpty() ? null : accepted.get(0).getPrice();
        List<BigDecimal> otherPrices = new ArrayList<>();
        if (verdict.verdict() != Verdict.NOT_ENOUGH_DATA) {
            for (ComparisonResponse other : compare(product)) {
                otherPrices.add(other.latestPrice());
            }
        }
        ConfidenceFinding finding = confidence.assess(verdict.verdict(), accepted.size(), historyDays, current,
                verdict.claimedDiscountPct(), otherPrices);
        List<PricePoint> history = accepted.stream().map(PricePoint::from).toList();
        return detailed.withConfidence(finding).withSaleStory(SaleStory.of(history, config).orElse(null));
    }

    /**
     * Cold start: a NOT_ENOUGH_DATA verdict gets the tracking progress, a LOW-confidence early check of the claimed
     * discount (EarlyDiscountCheck) and the cheapest other store, so a new product is not a dead end.
     * Any other verdict, or a product with no accepted price yet, is returned unchanged.
     */
    @Transactional
    public VerdictResponse withEarlyTracking(VerdictResponse verdict, Product product) {
        if (verdict == null || verdict.verdict() != Verdict.NOT_ENOUGH_DATA) {
            return verdict;
        }
        List<PriceObservation> accepted = observationRepository
                .findByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED);
        if (accepted.isEmpty()) {
            return verdict;
        }
        PricePoint snapshot = PricePoint.from(accepted.get(0)); // newest first: the price that was just seen
        List<PricePoint> earlier = new ArrayList<>();
        for (PriceObservation each : accepted.subList(1, accepted.size())) {
            earlier.add(PricePoint.from(each));
        }
        List<ComparisonResponse> others = compare(product);
        List<BigDecimal> otherPrices = new ArrayList<>();
        for (ComparisonResponse other : others) {
            otherPrices.add(other.latestPrice());
        }
        EarlyFinding finding = earlyCheck.evaluate(earlier, snapshot, otherPrices);

        Instant oldest = accepted.get(accepted.size() - 1).getObservedAt();
        long daysSinceFirst = Math.max(0, Duration.between(oldest, Instant.now()).toDays());
        long day = daysSinceFirst + 1;
        int checks = accepted.size();
        String progress = "Day " + day + " • " + checks + (checks == 1 ? " price" : " prices");

        return verdict.withEarlyTracking(new EarlyTrackingResponse("LOW", checks, day, progress,
                finding.assessment(), finding.reason(), others.size(), others.isEmpty() ? null : others.get(0)));
    }

    /** GET /api/products/{id}/history?days=30 or 90 (FR-34: accepted observations only). */
    public ProductHistoryResponse history(Long productId, int days) {
        if (days != 30 && days != 90) {
            throw new ValidationException("days must be 30 or 90");
        }
        Product product = find(productId);
        Instant from = Instant.now().minus(Duration.ofDays(days));
        List<PriceObservation> accepted = observationRepository
                .findByProductAndStatusAndObservedAtAfterOrderByObservedAtAsc(product, ObservationStatus.ACCEPTED, from);

        List<ProductHistoryResponse.Point> points = new ArrayList<>();
        for (PriceObservation observation : accepted) {
            points.add(new ProductHistoryResponse.Point(observation.getPrice(), observation.getClaimedOriginalPrice(),
                    observation.isDiscountBadgeShown(), observation.getObservedAt()));
        }
        long acceptedCount = observationRepository.countByProductAndStatus(product, ObservationStatus.ACCEPTED);
        long flaggedCount = observationRepository.countByProductAndStatus(product, ObservationStatus.FLAGGED);
        Instant lastSeen = observationRepository
                .findFirstByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED)
                .map(PriceObservation::getObservedAt)
                .orElse(null);

        return new ProductHistoryResponse(product.getId(), product.getTitle(), product.getStore().getName(),
                product.getUrl(), product.getImageUrl(), days, points, acceptedCount, flaggedCount, lastSeen);
    }

    /**
     * GET /api/products/{id}/compare: the same product at OTHER stores, cheapest first.
     * Titles are compared word by word ("normalised": lower case, no punctuation, filler words removed);
     * two titles match when at least half of all their different words are shared (Jaccard similarity).
     * One row per store: when a store has several matching listings (colours, sizes, copies of one page), only the
     * closest match is kept, the cheaper one when two match equally well.
     */
    public List<ComparisonResponse> compare(Long productId) {
        return compare(find(productId));
    }

    private List<ComparisonResponse> compare(Product product) {
        Set<String> words = normalisedWords(product.getTitle());
        if (words.isEmpty()) {
            return List.of();
        }

        // Candidates: products whose title contains one of the two longest (most specific) words.
        List<String> searchWords = new ArrayList<>(words);
        searchWords.sort(Comparator.comparingInt(String::length).reversed());
        Map<Long, Product> candidates = new LinkedHashMap<>();
        for (String word : searchWords.subList(0, Math.min(2, searchWords.size()))) {
            for (Product candidate : productRepository.findTop100ByTitleContainingIgnoreCase(word)) {
                candidates.put(candidate.getId(), candidate);
            }
        }

        Map<Long, ComparisonResponse> bestPerStore = new LinkedHashMap<>();
        for (Product candidate : candidates.values()) {
            if (candidate.getId().equals(product.getId()) || candidate.getStore().getId().equals(product.getStore().getId())) {
                continue; // same product, or the same store
            }
            if (candidate.getStore().isSampleStore() != product.getStore().isSampleStore()) {
                continue; // made-up prices must not support or contradict a real shop's price
            }
            int similarity = similarityPercent(words, normalisedWords(candidate.getTitle()));
            if (similarity < MIN_SIMILARITY_PERCENT) {
                continue;
            }
            Optional<PriceObservation> latest = observationRepository
                    .findFirstByProductAndStatusOrderByObservedAtDesc(candidate, ObservationStatus.ACCEPTED);
            if (latest.isEmpty()) {
                continue;
            }
            ComparisonResponse row = new ComparisonResponse(candidate.getId(), candidate.getTitle(),
                    candidate.getStore().getName(), candidate.getStore().getCurrency(), candidate.getUrl(),
                    latest.get().getPrice(), latest.get().getObservedAt(), similarity);
            bestPerStore.merge(candidate.getStore().getId(), row, ProductService::closerMatch);
        }
        List<ComparisonResponse> result = new ArrayList<>(bestPerStore.values());
        result.sort(Comparator.comparing(ComparisonResponse::latestPrice));
        return result.size() > MAX_COMPARISONS ? result.subList(0, MAX_COMPARISONS) : result;
    }

    /** Of two listings at one store, the closer title match; at the same match, the cheaper one. */
    static ComparisonResponse closerMatch(ComparisonResponse a, ComparisonResponse b) {
        if (a.similarityPercent() != b.similarityPercent()) {
            return a.similarityPercent() > b.similarityPercent() ? a : b;
        }
        return a.latestPrice().compareTo(b.latestPrice()) <= 0 ? a : b;
    }

    /** The most products one search returns. */
    static final int MAX_SEARCH_RESULTS = 60;

    /**
     * GET /api/products/search: the dashboard's Compare tab. Every filter is optional.
     * @param query   words of the title, or a pasted product page address
     * @param store   store name (exact, any case)
     * @param verdict GENUINE, INFLATED (both inflated verdicts), PERPETUAL or EARLY (not enough history yet)
     * @param sort    "lowest" (cheapest first), "highest" or "newest" (default: newest price check first)
     * Only products with at least one accepted price are listed. Three queries in total, whatever the result size.
     */
    public List<ProductSummaryResponse> search(String query, String store, String verdict, String sort) {
        String words = query == null ? "" : query.trim();
        List<Product> candidates;
        if (words.matches("(?i)https?://.+")) {
            candidates = productRepository.findTop20ByUrlStartingWith(words.replaceAll("[?#].*$", ""));
        } else if (words.length() >= 2) {
            candidates = productRepository.findTop100ByTitleContainingIgnoreCase(words);
        } else if (words.isEmpty()) {
            candidates = productRepository.findTop200ByOrderByIdDesc();
        } else {
            throw new ValidationException("Type at least 2 letters to search");
        }
        String storeName = store == null ? "" : store.trim();
        Map<Long, Product> products = new LinkedHashMap<>();
        for (Product product : candidates) {
            if (storeName.isEmpty() || product.getStore().getName().equalsIgnoreCase(storeName)) {
                products.put(product.getId(), product);
            }
        }
        if (products.isEmpty()) {
            return List.of();
        }

        Map<Long, PriceObservation> latestPrices = new HashMap<>();
        for (PriceObservation each : observationRepository.findLatestForProducts(products.keySet(), ObservationStatus.ACCEPTED)) {
            latestPrices.put(each.getProduct().getId(), each);
        }
        Map<Long, Verdict> verdicts = new HashMap<>();
        for (DiscountVerdict each : verdictRepository.findLatestForProducts(products.keySet())) {
            verdicts.put(each.getProduct().getId(), each.getVerdict());
        }

        List<ProductSummaryResponse> result = new ArrayList<>();
        for (Product product : products.values()) {
            PriceObservation latest = latestPrices.get(product.getId());
            if (latest == null) {
                continue; // never had an accepted price: nothing to compare
            }
            Verdict productVerdict = verdicts.getOrDefault(product.getId(), Verdict.NOT_ENOUGH_DATA);
            if (!matchesVerdictFilter(productVerdict, verdict)) {
                continue;
            }
            result.add(new ProductSummaryResponse(product.getId(), product.getTitle(), product.getStore().getName(),
                    product.getUrl(), product.getImageUrl(), latest.getPrice(), latest.getClaimedOriginalPrice(),
                    productVerdict, latest.getObservedAt()));
        }
        result.sort(searchOrder(sort));
        return result.size() > MAX_SEARCH_RESULTS ? result.subList(0, MAX_SEARCH_RESULTS) : result;
    }

    /** The most products one background sync may ask for. */
    static final int MAX_TRACKED_IDS = 100;

    /**
     * GET /api/products/latest: the newest accepted price and verdict of each product. The extension asks from time to
     * time, so this browser's own history also grows while the shopper is away. Unknown products are left out.
     */
    public List<TrackedPriceResponse> latestPrices(List<Long> productIds) {
        if (productIds.isEmpty() || productIds.size() > MAX_TRACKED_IDS) {
            throw new ValidationException("Ask for 1 to " + MAX_TRACKED_IDS + " products");
        }
        Map<Long, Verdict> verdicts = new HashMap<>();
        for (DiscountVerdict each : verdictRepository.findLatestForProducts(productIds)) {
            verdicts.put(each.getProduct().getId(), each.getVerdict());
        }
        List<TrackedPriceResponse> result = new ArrayList<>();
        for (PriceObservation each : observationRepository.findLatestForProducts(productIds, ObservationStatus.ACCEPTED)) {
            Long id = each.getProduct().getId();
            result.add(new TrackedPriceResponse(id, each.getPrice(), each.getClaimedOriginalPrice(), each.getObservedAt(),
                    verdicts.getOrDefault(id, Verdict.NOT_ENOUGH_DATA)));
        }
        return result;
    }

    static boolean matchesVerdictFilter(Verdict verdict, String filter) {
        if (filter == null || filter.isBlank() || filter.equalsIgnoreCase("ALL")) {
            return true;
        }
        return switch (filter.trim().toUpperCase(Locale.ROOT)) {
            case "GENUINE" -> verdict == Verdict.GENUINE;
            case "INFLATED" -> verdict == Verdict.INFLATED_ORIGINAL || verdict == Verdict.PRICE_HIKE_BEFORE_SALE;
            case "PERPETUAL" -> verdict == Verdict.PERPETUAL_SALE;
            case "EARLY" -> verdict == Verdict.NOT_ENOUGH_DATA;
            default -> throw new ValidationException("verdict must be GENUINE, INFLATED, PERPETUAL or EARLY");
        };
    }

    static Comparator<ProductSummaryResponse> searchOrder(String sort) {
        String order = sort == null || sort.isBlank() ? "newest" : sort.trim().toLowerCase(Locale.ROOT);
        return switch (order) {
            case "lowest" -> Comparator.comparing(ProductSummaryResponse::latestPrice);
            case "highest" -> Comparator.comparing(ProductSummaryResponse::latestPrice).reversed();
            case "newest" -> Comparator.comparing(ProductSummaryResponse::lastSeen).reversed();
            default -> throw new ValidationException("sort must be lowest, highest or newest");
        };
    }

    /** "Haier 20L Solo Microwave Oven HMW-20SKB!" -> {haier, 20l, solo, microwave, oven, hmw, 20skb} */
    static Set<String> normalisedWords(String title) {
        Set<String> words = new HashSet<>();
        if (title == null) {
            return words;
        }
        for (String word : title.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.length() >= 2 && !FILLER_WORDS.contains(word)) {
                words.add(word);
            }
        }
        return words;
    }

    /** Shared words divided by all different words, as a percentage. */
    static int similarityPercent(Set<String> first, Set<String> second) {
        Set<String> shared = new HashSet<>(first);
        shared.retainAll(second);
        Set<String> all = new HashSet<>(first);
        all.addAll(second);
        return all.isEmpty() ? 0 : (int) Math.round(shared.size() * 100.0 / all.size());
    }

    private Product find(Long productId) {
        return productRepository.findById(productId).orElseThrow(ProductNotFoundException::new);
    }
}

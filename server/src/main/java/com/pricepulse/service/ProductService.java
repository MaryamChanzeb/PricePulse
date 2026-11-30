package com.pricepulse.service;

import com.pricepulse.dto.ComparisonResponse;
import com.pricepulse.dto.EarlyTrackingResponse;
import com.pricepulse.dto.ProductHistoryResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.rules.EarlyDiscountCheck;
import com.pricepulse.rules.EarlyFinding;
import com.pricepulse.rules.PricePoint;
import com.pricepulse.rules.RuleConfig;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
    private final RuleConfig config;

    public ProductService(ProductRepository productRepository, PriceObservationRepository observationRepository,
                          DiscountVerdictRepository verdictRepository, EarlyDiscountCheck earlyCheck, RuleConfig config) {
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.earlyCheck = earlyCheck;
        this.config = config;
    }

    /** GET /api/products/{id}/verdict */
    public VerdictResponse latestVerdict(Long productId) {
        Product product = find(productId);
        VerdictResponse latest = verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(VerdictResponse::from)
                .orElse(VerdictResponse.notAnalysedYet(product.getId()));
        return withEarlyTracking(latest, product);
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
        int checksNeeded = config.minObservations();
        int daysNeeded = config.minHistoryDays();
        int checks = Math.min(accepted.size(), checksNeeded);
        int day = (int) Math.min(daysSinceFirst + 1, daysNeeded);
        String progress = checks + " of " + checksNeeded + " checks • Day " + day + " of " + daysNeeded;

        return verdict.withEarlyTracking(new EarlyTrackingResponse("LOW", checks, checksNeeded, day, daysNeeded,
                progress, finding.assessment(), finding.reason(), others.size(), others.isEmpty() ? null : others.get(0)));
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

        List<ComparisonResponse> result = new ArrayList<>();
        for (Product candidate : candidates.values()) {
            if (candidate.getId().equals(product.getId()) || candidate.getStore().getId().equals(product.getStore().getId())) {
                continue; // same product, or the same store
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
            result.add(new ComparisonResponse(candidate.getId(), candidate.getTitle(), candidate.getStore().getName(),
                    candidate.getStore().getCurrency(), candidate.getUrl(), latest.get().getPrice(),
                    latest.get().getObservedAt(), similarity));
        }
        result.sort(Comparator.comparing(ComparisonResponse::latestPrice));
        return result.size() > MAX_COMPARISONS ? result.subList(0, MAX_COMPARISONS) : result;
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

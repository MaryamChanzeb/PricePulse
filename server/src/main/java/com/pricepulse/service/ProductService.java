package com.pricepulse.service;

import com.pricepulse.dto.ComparisonResponse;
import com.pricepulse.dto.ProductHistoryResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    public ProductService(ProductRepository productRepository, PriceObservationRepository observationRepository,
                          DiscountVerdictRepository verdictRepository) {
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
    }

    /** GET /api/products/{id}/verdict */
    public VerdictResponse latestVerdict(Long productId) {
        Product product = find(productId);
        return verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(VerdictResponse::from)
                .orElse(VerdictResponse.notAnalysedYet(product.getId()));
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
        Product product = find(productId);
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

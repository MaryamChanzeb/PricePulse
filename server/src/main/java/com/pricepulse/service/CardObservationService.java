package com.pricepulse.service;

import com.pricepulse.dto.CardObservationRequest;
import com.pricepulse.dto.CardObservationResponse;
import com.pricepulse.dto.ObservationRequest;
import com.pricepulse.dto.ObservationResponse;
import com.pricepulse.exception.ApiException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.service.ObservationService.Origin;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Passive tracking: records the prices on the product cards of a shop page the shopper is browsing, so that a
 * product has a history before anyone opens or watches it (no Watch click needed, sale or not).
 *
 * Each card goes through ObservationService.record() in its own transaction, so it gets every check a product page
 * gets: valid price (FR-10), store not disabled (FR-11), one price per shopper and product in 6 hours (FR-12),
 * a change of more than 60% held for the admin (FR-13). One bad card does not stop the others.
 */
@Service
public class CardObservationService {

    static final int MAX_CARDS = 40;
    static final Duration PAUSE_BETWEEN_PAGES = Duration.ofSeconds(1);

    private final ObservationService observationService;
    private final Map<Long, Instant> lastBatch = new ConcurrentHashMap<>();

    public CardObservationService(ObservationService observationService) {
        this.observationService = observationService;
    }

    public CardObservationResponse record(Long userId, CardObservationRequest request) {
        if (request == null || request.pageUrl() == null || request.cards() == null || request.cards().isEmpty()) {
            throw new ValidationException("No product cards were sent");
        }
        if (request.cards().size() > MAX_CARDS) {
            throw new ValidationException("At most " + MAX_CARDS + " product cards can be sent at once");
        }
        String shop = ObservationService.domainOf(request.pageUrl());
        waitBetweenPages(userId);

        List<CardObservationResponse.Result> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int recorded = 0;
        for (CardObservationRequest.Card card : request.cards()) {
            String url = card == null || card.url() == null ? null : LinkWatchService.withoutParameters(card.url());
            try {
                if (url == null || url.isEmpty()) {
                    throw new ValidationException("Page address is required");
                }
                if (!shop.equals(ObservationService.domainOf(url))) {
                    throw new ValidationException("The card links to another shop"); // never mix up two shops' prices
                }
                if (!seen.add(url)) {
                    throw new ValidationException("The same product was sent twice");
                }
                String sku = card.sku() == null || card.sku().isBlank() ? ObservationService.placeholderSku(url) : card.sku();
                ObservationResponse saved = observationService.record(userId, new ObservationRequest(url, sku,
                        card.title(), card.imageUrl(), card.price(), card.claimedOriginalPrice(),
                        card.claimedOriginalPrice() != null && !card.claimedOriginalPrice().isBlank(), card.currency()),
                        Origin.CARD);
                if (!saved.duplicate()) {
                    recorded++;
                }
                results.add(new CardObservationResponse.Result(url, saved.productId(), saved.status(), saved.duplicate(),
                        saved.verdict() == null ? null : saved.verdict().verdict(), null));
            } catch (ApiException refused) {
                results.add(new CardObservationResponse.Result(url, null, null, false, null, refused.getMessage()));
            }
        }
        return new CardObservationResponse(recorded, results);
    }

    /** One page of cards per second per shopper: infinite scrolling must not turn into a flood of requests. */
    private void waitBetweenPages(Long userId) {
        Instant now = Instant.now();
        Instant last = lastBatch.get(userId);
        if (last != null && last.isAfter(now.minus(PAUSE_BETWEEN_PAGES))) {
            throw new ValidationException("Too many product cards at once, please wait a moment");
        }
        lastBatch.put(userId, now);
    }
}

package com.pricepulse.service;

import com.pricepulse.dto.WatchItemResponse;
import com.pricepulse.exception.DuplicateWatchException;
import com.pricepulse.exception.NotLoggedInException;
import com.pricepulse.exception.ProductNotFoundException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.exception.WatchLimitExceededException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.User;
import com.pricepulse.model.Verdict;
import com.pricepulse.model.WatchItem;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.UserRepository;
import com.pricepulse.repository.WatchItemRepository;
import com.pricepulse.rules.AlertRule;
import com.pricepulse.rules.RuleConfig;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Watchlist rules and price alerts (FR-24 to FR-29, SDS 4.3). */
@Service
public class WatchlistService {

    private static final int SUMMARY_DAYS = 30;  // the card shows the lowest and highest price of the last 30 days
    private static final int TREND_POINTS = 30;  // at most this many points in the card's small trend line

    private final WatchItemRepository watchItemRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final List<AlertRule> alertRules;
    private final NotificationService notificationService;
    private final AlertEmailService alertEmails;
    private final RuleConfig config;

    /** Spring passes every @Component that extends AlertRule, sorted by @Order. */
    public WatchlistService(WatchItemRepository watchItemRepository, ProductRepository productRepository,
                            UserRepository userRepository, PriceObservationRepository observationRepository,
                            DiscountVerdictRepository verdictRepository, List<AlertRule> alertRules,
                            NotificationService notificationService, AlertEmailService alertEmails, RuleConfig config) {
        this.watchItemRepository = watchItemRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.alertRules = List.copyOf(alertRules);
        this.notificationService = notificationService;
        this.alertEmails = alertEmails;
        this.config = config;
    }

    /** FR-24 to FR-26: add a product with a target price. */
    @Transactional
    public WatchItemResponse add(Long userId, Long productId, BigDecimal targetPrice) {
        requireValidTarget(targetPrice);
        User user = findUser(userId);
        Product product = productRepository.findById(productId).orElseThrow(ProductNotFoundException::new);
        if (watchItemRepository.existsByUserAndProduct(user, product)) {
            throw new DuplicateWatchException();                              // FR-25
        }
        if (watchItemRepository.countByUser(user) >= config.watchlistLimit()) {
            throw new WatchLimitExceededException(config.watchlistLimit());   // FR-26
        }
        try {
            return toResponse(watchItemRepository.saveAndFlush(new WatchItem(user, product, targetPrice)));
        } catch (DataIntegrityViolationException sameTimeDuplicate) {
            throw new DuplicateWatchException(); // two clicks at once: the UNIQUE (user_id, product_id) key caught it
        }
    }

    /** FR-33: the shopper's watchlist with current price and latest verdict. */
    @Transactional(readOnly = true)
    public List<WatchItemResponse> list(Long userId) {
        List<WatchItemResponse> result = new ArrayList<>();
        for (WatchItem item : watchItemRepository.findByUserOrderByCreatedAtAsc(findUser(userId))) {
            result.add(toResponse(item));
        }
        return result;
    }

    /** FR-27: change the target. */
    @Transactional
    public WatchItemResponse changeTarget(Long userId, Long itemId, BigDecimal targetPrice) {
        requireValidTarget(targetPrice);
        WatchItem item = findOwnItem(userId, itemId);
        item.changeTarget(targetPrice);
        return toResponse(item);
    }

    /** FR-27: remove an item. */
    @Transactional
    public void remove(Long userId, Long itemId) {
        watchItemRepository.delete(findOwnItem(userId, itemId));
    }

    /**
     * SDS 4.3: called after every ACCEPTED observation. Loops over everyone watching the product.
     *  - armed item: ask each AlertRule (through the parent type); the first that fires sends ONE
     *    notification and the item is disarmed, so the same drop is never alerted twice (FR-28);
     *  - disarmed item: when the price is back above the target, arm it again (FR-29).
     * @return the number of notifications sent
     */
    @Transactional
    public int checkAlerts(Product product, BigDecimal previousPrice, BigDecimal newPrice) {
        int sent = 0;
        for (WatchItem item : watchItemRepository.findByProduct(product)) {
            BigDecimal target = item.getTargetPrice();
            if (item.isAlertArmed()) {
                for (AlertRule rule : alertRules) {
                    if (rule.isTriggered(previousPrice, newPrice, target)) {
                        String message = rule.message(product.getTitle(), previousPrice, newPrice, target);
                        notificationService.create(item.getUser(), product, message);
                        alertEmails.send(item.getUser(), product, "price alert for " + product.getTitle(), message, null);
                        item.disarm();
                        sent++;
                        break; // one notification per drop
                    }
                }
            } else if (newPrice.compareTo(target) > 0) {
                item.arm();
            }
        }
        return sent;
    }

    /**
     * Cold start ("Watch Price & Track"): the product has just collected enough history for its first real verdict,
     * so everyone watching it gets one notification saying so. Called once, by ObservationService, at that moment.
     * @return the number of notifications sent
     */
    @Transactional
    public int notifyHistoryReady(Product product, Verdict verdict) {
        int sent = 0;
        for (WatchItem item : watchItemRepository.findByProduct(product)) {
            String message = "Price Pulse now has enough price history for " + product.getTitle() + ". "
                    + VERDICT_MARK + verdictWords(verdict) + ".";
            notificationService.create(item.getUser(), product, message);
            alertEmails.send(item.getUser(), product, verdictWords(verdict) + " - " + product.getTitle(), message, verdict);
            sent++;
        }
        return sent;
    }

    /** Every verdict notification contains this text followed by the verdict words (used to avoid repeats). */
    static final String VERDICT_MARK = "Verdict: ";

    /**
     * Genuine, inflated (both kinds) and permanent sale are the three outcomes a shopper cares about.
     * True when two real verdicts fall into different outcomes, for example GENUINE then INFLATED_ORIGINAL.
     */
    public static boolean outcomeChanged(Verdict previous, Verdict current) {
        if (previous == null || current == null
                || previous == Verdict.NOT_ENOUGH_DATA || current == Verdict.NOT_ENOUGH_DATA) {
            return false;
        }
        return !verdictWords(previous).equals(verdictWords(current));
    }

    /**
     * More price history changed a product's outcome (for example Genuine Deal -> Inflated Discount): every watcher
     * gets one notification and e-mail. A watcher whose latest verdict notification for this product already
     * names the same outcome is skipped, so a verdict that goes back and forth does not repeat itself.
     * @return the number of notifications sent
     */
    @Transactional
    public int notifyVerdictChanged(Product product, Verdict previous, Verdict current) {
        if (!outcomeChanged(previous, current)) {
            return 0;
        }
        String words = verdictWords(current);
        int sent = 0;
        for (WatchItem item : watchItemRepository.findByProduct(product)) {
            String lastVerdictNotice = notificationService.latestMessageContaining(item.getUser(), product, VERDICT_MARK);
            if (lastVerdictNotice != null && lastVerdictNotice.contains(VERDICT_MARK + words)) {
                continue; // this shopper was already told this outcome
            }
            String message = "More price history changed the verdict for " + product.getTitle() + ". "
                    + VERDICT_MARK + words + " (was " + verdictWords(previous) + ").";
            notificationService.create(item.getUser(), product, message);
            alertEmails.send(item.getUser(), product, words + " - " + product.getTitle(), message, current);
            sent++;
        }
        return sent;
    }

    static String verdictWords(Verdict verdict) {
        return switch (verdict) {
            case GENUINE -> "Genuine Deal";
            case INFLATED_ORIGINAL, PRICE_HIKE_BEFORE_SALE -> "Inflated Discount";
            case PERPETUAL_SALE -> "Permanent Sale";
            case NOT_ENOUGH_DATA -> "Not enough data yet";
        };
    }

    private WatchItemResponse toResponse(WatchItem item) {
        Product product = item.getProduct();
        // every accepted price, newest first: the current price, the progress and the last 30 days in one query
        List<PriceObservation> history = observationRepository
                .findByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED);
        BigDecimal currentPrice = history.isEmpty() ? null : history.get(0).getPrice();
        Verdict verdict = verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(saved -> saved.getVerdict())
                .orElse(Verdict.NOT_ENOUGH_DATA);

        Instant from = Instant.now().minus(Duration.ofDays(SUMMARY_DAYS));
        List<BigDecimal> lastDays = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0; i--) { // oldest first, for the trend line
            if (history.get(i).getObservedAt().isAfter(from)) {
                lastDays.add(history.get(i).getPrice());
            }
        }
        List<BigDecimal> trend = lastDays.size() > TREND_POINTS
                ? lastDays.subList(lastDays.size() - TREND_POINTS, lastDays.size())
                : lastDays;
        long daysTracked = history.isEmpty() ? 0
                : Duration.between(history.get(history.size() - 1).getObservedAt(), Instant.now()).toDays();

        return new WatchItemResponse(item.getId(), product.getId(), product.getTitle(), product.getStore().getName(),
                product.getUrl(), product.getImageUrl(), currentPrice, item.getTargetPrice(), item.isAlertArmed(),
                verdict, item.getCreatedAt(),
                lastDays.stream().min(BigDecimal::compareTo).orElse(null),
                lastDays.stream().max(BigDecimal::compareTo).orElse(null),
                List.copyOf(trend), history.size(), daysTracked);
    }

    private void requireValidTarget(BigDecimal targetPrice) {
        if (targetPrice == null || targetPrice.signum() <= 0) {
            throw new ValidationException("Target price must be greater than zero");
        }
        if (targetPrice.compareTo(config.maxPrice()) > 0) {
            throw new ValidationException("Target price is too high");
        }
    }

    private WatchItem findOwnItem(Long userId, Long itemId) {
        return watchItemRepository.findByIdAndUser(itemId, findUser(userId))
                .orElseThrow(() -> new ProductNotFoundException("Watch item not found"));
    }

    private User findUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(NotLoggedInException::new);
    }
}

package com.pricepulse.service;

import com.pricepulse.model.DiscountVerdict;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.Product;
import com.pricepulse.model.User;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.NotificationRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.UserRepository;
import com.pricepulse.rules.PricePoint;
import com.pricepulse.rules.RuleConfig;
import com.pricepulse.rules.SaleStory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tells a shopper about a sale on a product they only looked at (no Watch click): the background checks found the sale
 * AFTER the shopper last saw the product, and its history shows whether the discount is real.
 *
 * A shopper scrolls past hundreds of products, so this is a digest: at most one a day per shopper, with the few
 * largest claimed discounts, as notifications and ONE e-mail. Each outcome of a product is told once. What was sent is
 * read back from the notifications table, so a restart never sends it twice. Watched products are not
 * included: WatchlistService already alerts about those at once.
 */
@Service
public class SeenProductAlertService {

    static final String MARK = "Sale on a product you looked at: ";
    static final int MAX_PRODUCTS = 5;
    static final Duration ONE_DIGEST_PER = Duration.ofHours(24);
    private static final Duration VERDICTS_FROM = Duration.ofDays(3);
    private static final Duration SEEN_WITHIN = Duration.ofDays(90);
    private static final int MAX_TITLE = 120;
    private static final int MAX_MESSAGE = 500;
    private static final Logger log = LoggerFactory.getLogger(SeenProductAlertService.class);

    private final DiscountVerdictRepository verdictRepository;
    private final PriceObservationRepository observationRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final AlertEmailService alertEmails;
    private final RuleConfig rules;
    private final boolean enabled;

    public SeenProductAlertService(DiscountVerdictRepository verdictRepository,
                                   PriceObservationRepository observationRepository,
                                   NotificationRepository notificationRepository, UserRepository userRepository,
                                   NotificationService notificationService, AlertEmailService alertEmails,
                                   RuleConfig rules, @Value("${pricepulse.seen-alerts.enabled:true}") boolean enabled) {
        this.verdictRepository = verdictRepository;
        this.observationRepository = observationRepository;
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.alertEmails = alertEmails;
        this.rules = rules;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${pricepulse.seen-alerts.initial-delay:PT15M}",
               fixedDelayString = "${pricepulse.seen-alerts.interval:PT1H}")
    @Transactional
    public void scheduledRun() {
        if (enabled) {
            int sent = sendDigests(Instant.now());
            if (sent > 0) {
                log.info("Sale digests sent to {} shopper(s)", sent);
            }
        }
    }

    /** @return the number of shoppers who got a digest */
    @Transactional
    public int sendDigests(Instant now) {
        Map<Long, DiscountVerdict> sales = new HashMap<>();
        for (DiscountVerdict verdict : verdictRepository.findLatestSaleVerdictsSince(now.minus(VERDICTS_FROM))) {
            if (!verdict.getProduct().getStore().isSampleStore()) { // no e-mails about made-up sales
                sales.put(verdict.getProduct().getId(), verdict);
            }
        }
        if (sales.isEmpty()) {
            return 0;
        }
        Map<Long, List<DiscountVerdict>> perUser = new HashMap<>();
        for (Object[] row : observationRepository.lastSeenByNonWatchers(sales.keySet(), now.minus(SEEN_WITHIN))) {
            DiscountVerdict sale = sales.get((Long) row[0]);
            Instant lastSeen = (Instant) row[2];
            if (sale.getObservation().getObservedAt().isAfter(lastSeen)) { // found after this shopper's last look
                perUser.computeIfAbsent((Long) row[1], id -> new ArrayList<>()).add(sale);
            }
        }
        int shoppers = 0;
        for (User user : userRepository.findAllById(perUser.keySet())) {
            if (user.getEmail().endsWith(".local") // the sample-data account: nobody reads it
                    || notificationRepository.existsByUserAndMessageStartingWithAndCreatedAtAfter(user, MARK, now.minus(ONE_DIGEST_PER))) {
                continue;
            }
            if (sendDigest(user, perUser.get(user.getId()))) {
                shoppers++;
            }
        }
        return shoppers;
    }

    private boolean sendDigest(User user, List<DiscountVerdict> sales) {
        sales.sort(Comparator.comparing(DiscountVerdict::getClaimedDiscountPct).reversed());
        List<AlertEmailService.DigestItem> items = new ArrayList<>();
        for (DiscountVerdict sale : sales) {
            if (items.size() == MAX_PRODUCTS) {
                break;
            }
            Product product = sale.getProduct();
            String words = WatchlistService.VERDICT_MARK + WatchlistService.verdictWords(sale.getVerdict());
            String told = notificationService.latestMessageContaining(user, product, WatchlistService.VERDICT_MARK);
            if (told != null && told.contains(words)) {
                continue; // this shopper already knows this outcome
            }
            List<PricePoint> history = observationRepository
                    .findByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED)
                    .stream().map(PricePoint::from).toList();
            String detail = SaleStory.of(history, rules).map(SaleStory::summary).orElse(sale.getReason());
            notificationService.create(user, product,
                    shorten(MARK + shorten(product.getTitle(), MAX_TITLE) + ". " + words + ". " + detail, MAX_MESSAGE));
            items.add(new AlertEmailService.DigestItem(product, sale.getVerdict(), detail));
        }
        if (items.isEmpty()) {
            return false;
        }
        alertEmails.sendDigest(user, items);
        return true;
    }

    private static String shorten(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length - 3) + "...";
    }
}

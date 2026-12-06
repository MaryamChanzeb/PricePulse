package com.pricepulse.service;

import com.pricepulse.dto.AdminOverviewResponse;
import com.pricepulse.dto.ExtensionUserResponse;
import com.pricepulse.exception.NotLoggedInException;
import com.pricepulse.exception.RoleAccessDeniedException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.User;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.UserRepository;
import com.pricepulse.repository.WatchItemRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin dashboard figures: the KPI cards and the "Extension users" table. Everything is counted from the existing
 * tables (prices a user sent with the extension, products a user watches), so no new column is needed.
 */
@Service
public class AdminInsightsService {

    static final int ACTIVE_DAYS = 30;
    static final int MAX_USERS = 200;

    private final UserRepository userRepository;
    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final WatchItemRepository watchItemRepository;
    private final Clock clock;

    @Autowired
    public AdminInsightsService(UserRepository userRepository, StoreRepository storeRepository,
                                ProductRepository productRepository, PriceObservationRepository observationRepository,
                                WatchItemRepository watchItemRepository) {
        this(userRepository, storeRepository, productRepository, observationRepository, watchItemRepository,
                Clock.systemUTC());
    }

    AdminInsightsService(UserRepository userRepository, StoreRepository storeRepository, ProductRepository productRepository,
                         PriceObservationRepository observationRepository, WatchItemRepository watchItemRepository,
                         Clock clock) {
        this.userRepository = userRepository;
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.watchItemRepository = watchItemRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AdminOverviewResponse overview(Long adminId) {
        requireReviewer(adminId);
        Instant since = clock.instant().minus(Duration.ofDays(ACTIVE_DAYS));
        return new AdminOverviewResponse(userRepository.countShoppers(), observationRepository.countActiveUsersSince(since),
                ACTIVE_DAYS, productRepository.count(), observationRepository.count(),
                observationRepository.countByStatus(ObservationStatus.FLAGGED), storeRepository.countBySupportedTrue(),
                storeRepository.count());
    }

    /** Shoppers with their extension activity, most recently active first; accounts with no activity last. */
    @Transactional(readOnly = true)
    public List<ExtensionUserResponse> extensionUsers(Long adminId) {
        requireReviewer(adminId);
        Map<Long, Object[]> sent = new HashMap<>();
        for (Object[] row : observationRepository.activityPerUser()) {
            sent.put((Long) row[0], row);
        }
        Map<Long, Object[]> watched = new HashMap<>();
        for (Object[] row : watchItemRepository.watchingPerUser()) {
            watched.put((Long) row[0], row);
        }
        Instant now = clock.instant();
        List<ExtensionUserResponse> result = new ArrayList<>();
        for (User user : userRepository.findShoppersNewestFirst()) {
            Object[] prices = sent.get(user.getId());
            Object[] watches = watched.get(user.getId());
            long pricesSent = prices == null ? 0 : (Long) prices[1];
            long watching = watches == null ? 0 : (Long) watches[1];
            Instant last = latest(prices == null ? null : (Instant) prices[2], watches == null ? null : (Instant) watches[2]);
            result.add(new ExtensionUserResponse(user.getId(), user.getName(), mask(user.getEmail()), user.getRole().name(),
                    user.getCreatedAt(), last, pricesSent, watching, status(last, now)));
        }
        result.sort(Comparator.comparing(ExtensionUserResponse::lastActivity,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return result.size() > MAX_USERS ? result.subList(0, MAX_USERS) : result;
    }

    static String status(Instant last, Instant now) {
        if (last == null) {
            return "NO_ACTIVITY";
        }
        Duration age = Duration.between(last, now);
        if (age.compareTo(Duration.ofDays(7)) <= 0) {
            return "ACTIVE";
        }
        return age.compareTo(Duration.ofDays(ACTIVE_DAYS)) <= 0 ? "IDLE" : "INACTIVE";
    }

    /** maryam@mail.pk -> ma***@mail.pk */
    static String mask(String email) {
        if (email == null) {
            return "";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.substring(0, Math.min(2, at)) + "***" + email.substring(at);
    }

    private static Instant latest(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isAfter(b) ? a : b;
    }

    private void requireReviewer(Long adminId) {
        User user = userRepository.findById(adminId).orElseThrow(NotLoggedInException::new);
        if (!user.canReviewObservations()) {
            throw new RoleAccessDeniedException();
        }
    }
}

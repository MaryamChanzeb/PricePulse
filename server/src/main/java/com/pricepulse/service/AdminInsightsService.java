package com.pricepulse.service;

import com.pricepulse.dto.AdminDashboardResponse;
import com.pricepulse.dto.AdminOverviewResponse;
import com.pricepulse.dto.ExtensionUserResponse;
import com.pricepulse.dto.UserProductResponse;
import com.pricepulse.exception.NotLoggedInException;
import com.pricepulse.exception.RoleAccessDeniedException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.User;
import com.pricepulse.repository.AdminAnalyticsRepository;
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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Admin dashboard figures: the Overview dashboard, the KPI cards and the "Extension users" table. Prices sent and
 * products viewed come from price_observations, watched products from watchlist_items, and usage time from the
 * extension_usage heartbeats (when that table exists, see AdminAnalyticsRepository).
 */
@Service
public class AdminInsightsService {

    static final int ACTIVE_DAYS = 30;
    static final int MAX_USERS = 200;
    static final int ACTIVITY_DAYS = 14;
    static final int TOP_ENTRIES = 6;
    static final int USER_PRODUCTS = 20;
    /** A heartbeat within this time = "online now" (the extension sends one about every minute). */
    static final Duration ONLINE_WINDOW = Duration.ofMinutes(3);

    private final UserRepository userRepository;
    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final PriceObservationRepository observationRepository;
    private final WatchItemRepository watchItemRepository;
    private final AdminAnalyticsRepository analytics;
    private final Clock clock;

    @Autowired
    public AdminInsightsService(UserRepository userRepository, StoreRepository storeRepository,
                                ProductRepository productRepository, PriceObservationRepository observationRepository,
                                WatchItemRepository watchItemRepository, AdminAnalyticsRepository analytics) {
        this(userRepository, storeRepository, productRepository, observationRepository, watchItemRepository, analytics,
                Clock.systemUTC());
    }

    AdminInsightsService(UserRepository userRepository, StoreRepository storeRepository, ProductRepository productRepository,
                         PriceObservationRepository observationRepository, WatchItemRepository watchItemRepository,
                         AdminAnalyticsRepository analytics, Clock clock) {
        this.userRepository = userRepository;
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.observationRepository = observationRepository;
        this.watchItemRepository = watchItemRepository;
        this.analytics = analytics;
        this.clock = clock;
    }

    /** The Overview dashboard: KPI cards, the last 14 days, top products and stores, and moderation. */
    public AdminDashboardResponse dashboard(Long adminId) {
        requireReviewer(adminId);
        Instant now = clock.instant();
        ZoneId zone = ZoneId.of(AdminAnalyticsRepository.ZONE);
        LocalDate today = LocalDate.ofInstant(now, zone);
        boolean tracked = analytics.usageTracked();
        AdminDashboardResponse.Kpis kpis = new AdminDashboardResponse.Kpis(
                userRepository.countShoppers(),
                analytics.activeUsersSince(today.atStartOfDay(zone).toInstant()),
                analytics.usersSeenSince(now.minus(ONLINE_WINDOW)),
                analytics.productsViewed(),
                analytics.totalUsageSeconds(),
                observationRepository.countByStatus(ObservationStatus.FLAGGED));
        List<AdminDashboardResponse.DayActivity> activity = analytics.activityByDay(today.minusDays(ACTIVITY_DAYS - 1L))
                .stream()
                .map((day) -> new AdminDashboardResponse.DayActivity(day.day(), day.activeUsers(), day.productsViewed(),
                        day.usageSeconds()))
                .toList();
        Instant month = now.minus(Duration.ofDays(ACTIVE_DAYS));
        Map<String, Long> moderation = new TreeMap<>();
        for (ObservationStatus status : ObservationStatus.values()) {
            moderation.put(status.name(), 0L);
        }
        moderation.putAll(analytics.shopperPricesByStatus());
        moderation.put(ObservationStatus.FLAGGED.name(), kpis.flaggedWaiting()); // every flagged price waits, also the tracker's
        return new AdminDashboardResponse(kpis, activity, top(analytics.topProducts(month, TOP_ENTRIES)),
                top(analytics.topStores(month, TOP_ENTRIES)), moderation, tracked);
    }

    /** The products one shopper's extension recorded, most recent first (the "Products viewed" breakdown). */
    public List<UserProductResponse> productsOf(Long adminId, Long userId) {
        requireReviewer(adminId);
        return analytics.recentProductsOf(userId, USER_PRODUCTS).stream()
                .map((p) -> new UserProductResponse(p.productId(), p.title(), p.storeName(), p.url(), p.lastSeen(),
                        p.times(), p.lastPrice()))
                .toList();
    }

    private static List<AdminDashboardResponse.TopEntry> top(List<AdminAnalyticsRepository.TopItem> items) {
        return items.stream()
                .map((item) -> new AdminDashboardResponse.TopEntry(item.id(), item.name(), item.detail(), item.count(),
                        item.viewers()))
                .toList();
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
        boolean tracked = analytics.usageTracked();
        Map<Long, AdminAnalyticsRepository.Usage> usage = analytics.usagePerUser();
        Map<Long, Long> viewed = analytics.productsViewedPerUser();
        Instant now = clock.instant();
        List<ExtensionUserResponse> result = new ArrayList<>();
        for (User user : userRepository.findShoppersNewestFirst()) {
            Object[] prices = sent.get(user.getId());
            Object[] watches = watched.get(user.getId());
            AdminAnalyticsRepository.Usage used = usage.get(user.getId());
            long pricesSent = prices == null ? 0 : (Long) prices[1];
            long watching = watches == null ? 0 : (Long) watches[1];
            Instant last = latest(prices == null ? null : (Instant) prices[2], watches == null ? null : (Instant) watches[2]);
            last = latest(last, used == null ? null : used.lastSeen());
            Long seconds = tracked ? (used == null ? 0L : used.seconds()) : null;
            result.add(new ExtensionUserResponse(user.getId(), user.getName(), mask(user.getEmail()), user.getRole().name(),
                    user.getCreatedAt(), last, pricesSent, watching, status(last, now), seconds,
                    viewed.getOrDefault(user.getId(), 0L)));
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

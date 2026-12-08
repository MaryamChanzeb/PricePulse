package com.pricepulse.service;

import com.pricepulse.TestUsers;
import com.pricepulse.dto.AdminDashboardResponse;
import com.pricepulse.dto.AdminOverviewResponse;
import com.pricepulse.dto.ExtensionUserResponse;
import com.pricepulse.exception.RoleAccessDeniedException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.User;
import com.pricepulse.repository.AdminAnalyticsRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.repository.ProductRepository;
import com.pricepulse.repository.StoreRepository;
import com.pricepulse.repository.UserRepository;
import com.pricepulse.repository.WatchItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Admin dashboard: KPI cards and the "Extension users" table, counted from existing tables. */
class AdminInsightsServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final StoreRepository stores = mock(StoreRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final PriceObservationRepository observations = mock(PriceObservationRepository.class);
    private final WatchItemRepository watches = mock(WatchItemRepository.class);
    private final AdminAnalyticsRepository analytics = mock(AdminAnalyticsRepository.class);
    private AdminInsightsService service;
    private User admin;

    @BeforeEach
    void setUp() {
        service = new AdminInsightsService(users, stores, products, observations, watches, analytics,
                Clock.fixed(NOW, ZoneOffset.UTC));
        admin = TestUsers.admin(9L, "admin@pp.pk");
        when(users.findById(9L)).thenReturn(Optional.of(admin));
    }

    @Test
    void overviewCountsEveryCard() {
        when(users.countShoppers()).thenReturn(12L);
        when(observations.countActiveUsersSince(any())).thenReturn(5L);
        when(products.count()).thenReturn(40L);
        when(observations.count()).thenReturn(300L);
        when(observations.countByStatus(ObservationStatus.FLAGGED)).thenReturn(2L);
        when(stores.countBySupportedTrue()).thenReturn(3L);
        when(stores.count()).thenReturn(4L);

        AdminOverviewResponse overview = service.overview(9L);

        assertThat(overview).isEqualTo(new AdminOverviewResponse(12, 5, 30, 40, 300, 2, 3, 4));
    }

    @Test
    void extensionUsersAreMaskedSortedAndGivenAStatus() {
        User sara = TestUsers.shopper(1L, "sara@mail.pk");
        User ali = TestUsers.shopper(2L, "ali@mail.pk");
        User newcomer = TestUsers.shopper(3L, "n@mail.pk");
        when(users.findShoppersNewestFirst()).thenReturn(List.of(newcomer, ali, sara));
        when(observations.activityPerUser()).thenReturn(List.of(
                new Object[] {1L, 14L, NOW.minus(Duration.ofDays(2))},
                new Object[] {2L, 3L, NOW.minus(Duration.ofDays(40))}));
        when(watches.watchingPerUser()).thenReturn(List.<Object[]>of(new Object[] {2L, 1L, NOW.minus(Duration.ofDays(20))}));

        List<ExtensionUserResponse> rows = service.extensionUsers(9L);

        assertThat(rows).extracting(ExtensionUserResponse::maskedEmail).containsExactly("sa***@mail.pk", "al***@mail.pk", "n***@mail.pk");
        assertThat(rows).extracting(ExtensionUserResponse::status).containsExactly("ACTIVE", "IDLE", "NO_ACTIVITY");
        assertThat(rows.get(0).pricesSent()).isEqualTo(14);
        assertThat(rows.get(1).watching()).isEqualTo(1);
        assertThat(rows.get(1).lastActivity()).isEqualTo(NOW.minus(Duration.ofDays(20))); // the newer of the two
        assertThat(rows.get(0).usageSeconds()).isNull(); // usage table not there yet: "not tracked", not 0
    }

    @Test
    void extensionUsersShowUsageTimeProductsViewedAndTheLatestHeartbeat() {
        User sara = TestUsers.shopper(1L, "sara@mail.pk");
        User newcomer = TestUsers.shopper(3L, "n@mail.pk");
        when(users.findShoppersNewestFirst()).thenReturn(List.of(newcomer, sara));
        when(observations.activityPerUser()).thenReturn(List.<Object[]>of(new Object[] {1L, 4L, NOW.minus(Duration.ofDays(3))}));
        when(watches.watchingPerUser()).thenReturn(List.of());
        when(analytics.usageTracked()).thenReturn(true);
        when(analytics.usagePerUser()).thenReturn(Map.of(1L, new AdminAnalyticsRepository.Usage(9300, NOW.minus(Duration.ofMinutes(12)))));
        when(analytics.productsViewedPerUser()).thenReturn(Map.of(1L, 37L));

        List<ExtensionUserResponse> rows = service.extensionUsers(9L);

        assertThat(rows.get(0).usageSeconds()).isEqualTo(9300L);
        assertThat(rows.get(0).productsViewed()).isEqualTo(37);
        assertThat(rows.get(0).lastActivity()).isEqualTo(NOW.minus(Duration.ofMinutes(12))); // the heartbeat is newer
        assertThat(rows.get(1).usageSeconds()).isZero();
        assertThat(rows.get(1).status()).isEqualTo("NO_ACTIVITY");
    }

    @Test
    void dashboardCombinesKpisActivityTopListsAndModeration() {
        when(users.countShoppers()).thenReturn(12L);
        when(analytics.usageTracked()).thenReturn(true);
        when(analytics.activeUsersSince(any())).thenReturn(4L);
        when(analytics.usersSeenSince(any())).thenReturn(1L);
        when(analytics.productsViewed()).thenReturn(250L);
        when(analytics.totalUsageSeconds()).thenReturn(7200L);
        when(observations.countByStatus(ObservationStatus.FLAGGED)).thenReturn(3L);
        LocalDate today = LocalDate.of(2026, 12, 6);
        when(analytics.activityByDay(today.minusDays(13))).thenReturn(List.of(
                new AdminAnalyticsRepository.Day(today.minusDays(1), 2, 30, 600),
                new AdminAnalyticsRepository.Day(today, 4, 55, 1200)));
        when(analytics.topProducts(any(), anyInt())).thenReturn(List.of(
                new AdminAnalyticsRepository.TopItem(5L, "Crew Neck T-Shirt", "Outfitters", 9, 3)));
        when(analytics.topStores(any(), anyInt())).thenReturn(List.of());
        when(analytics.shopperPricesByStatus()).thenReturn(Map.of("ACCEPTED", 240L, "FLAGGED", 2L));

        AdminDashboardResponse dashboard = service.dashboard(9L);

        assertThat(dashboard.kpis()).isEqualTo(new AdminDashboardResponse.Kpis(12, 4, 1, 250, 7200, 3));
        assertThat(dashboard.activity()).extracting(AdminDashboardResponse.DayActivity::productsViewed).containsExactly(30L, 55L);
        assertThat(dashboard.topProducts().get(0).name()).isEqualTo("Crew Neck T-Shirt");
        // REJECTED is listed even with no row; FLAGGED counts every waiting price, the tracker's too
        assertThat(dashboard.moderation()).containsEntry("ACCEPTED", 240L).containsEntry("FLAGGED", 3L).containsEntry("REJECTED", 0L);
        assertThat(dashboard.usageTracked()).isTrue();
    }

    @Test
    void statusBoundaries() {
        assertThat(AdminInsightsService.status(NOW.minus(Duration.ofDays(31)), NOW)).isEqualTo("INACTIVE");
        assertThat(AdminInsightsService.status(null, NOW)).isEqualTo("NO_ACTIVITY");
    }

    @Test
    void shoppersCannotSeeIt() {
        when(users.findById(1L)).thenReturn(Optional.of(TestUsers.shopper(1L, "sara@mail.pk")));
        assertThatThrownBy(() -> service.extensionUsers(1L)).isInstanceOf(RoleAccessDeniedException.class);
    }
}

package com.pricepulse.service;

import com.pricepulse.repository.AdminAnalyticsRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Usage heartbeats: capped, never faster than the time that really passed, counted on the Pakistan day. */
class TelemetryServiceTest {

    private final AdminAnalyticsRepository analytics = mock(AdminAnalyticsRepository.class);
    private Instant now = Instant.parse("2026-12-06T20:00:00Z"); // 01:00 on 7 Dec in Pakistan
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    private final TelemetryService service = new TelemetryService(analytics, clock);

    @Test
    void firstHeartbeatIsCappedAndCountedOnThePakistanDay() {
        assertThat(service.heartbeat(1L, 999)).isEqualTo(TelemetryService.MAX_SECONDS);
        verify(analytics).addUsage(eq(1L), eq(LocalDate.of(2026, 12, 7)), eq(120), eq(now));
    }

    @Test
    void heartbeatsTooCloseAreIgnoredAndLaterOnesCountOnlyTheRealGap() {
        service.heartbeat(1L, 60);
        now = now.plusSeconds(10);
        assertThat(service.heartbeat(1L, 60)).isZero(); // a second tab, 10 s later
        now = now.plusSeconds(35);
        assertThat(service.heartbeat(1L, 60)).isEqualTo(45); // 45 s since the last counted one, not 60
    }

    @Test
    void zeroSecondsIsNotStored() {
        assertThat(service.heartbeat(2L, 0)).isZero();
        verify(analytics, never()).addUsage(anyLong(), any(), anyInt(), any());
    }

    @Test
    void usersAreCountedSeparately() {
        service.heartbeat(1L, 60);
        assertThat(service.heartbeat(2L, 60)).isEqualTo(60);
        now = now.plus(Duration.ofMinutes(1));
        assertThat(service.heartbeat(1L, 60)).isEqualTo(60);
    }
}

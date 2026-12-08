package com.pricepulse.service;

import com.pricepulse.repository.AdminAnalyticsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Extension usage time for the admin dashboard. The extension sends a heartbeat about once a minute while the
 * shopper is really using a shop page. A heartbeat never counts more than the time since the last accepted one
 * (several open tabs do not add up) and never more than {@link #MAX_SECONDS}; heartbeats closer than
 * {@link #MIN_GAP} are ignored.
 */
@Service
public class TelemetryService {

    static final int MAX_SECONDS = 120;
    static final Duration MIN_GAP = Duration.ofSeconds(30);

    private final AdminAnalyticsRepository analytics;
    private final Clock clock;
    private final Map<Long, Instant> lastBeat = new ConcurrentHashMap<>();

    @Autowired
    public TelemetryService(AdminAnalyticsRepository analytics) {
        this(analytics, Clock.systemUTC());
    }

    TelemetryService(AdminAnalyticsRepository analytics, Clock clock) {
        this.analytics = analytics;
        this.clock = clock;
    }

    /** Returns the seconds that were counted (0 when the heartbeat was ignored). */
    public int heartbeat(Long userId, Integer activeSeconds) {
        Instant now = clock.instant();
        int seconds = Math.max(0, Math.min(MAX_SECONDS, activeSeconds == null ? 60 : activeSeconds));
        Instant previous = lastBeat.get(userId);
        if (previous != null) {
            Duration gap = Duration.between(previous, now);
            if (gap.compareTo(MIN_GAP) < 0) {
                return 0;
            }
            seconds = (int) Math.min(seconds, gap.getSeconds());
        }
        if (seconds == 0) {
            return 0;
        }
        lastBeat.put(userId, now);
        analytics.addUsage(userId, LocalDate.ofInstant(now, ZoneId.of(AdminAnalyticsRepository.ZONE)), seconds, now);
        return seconds;
    }
}

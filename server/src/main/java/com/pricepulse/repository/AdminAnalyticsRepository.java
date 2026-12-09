package com.pricepulse.repository;

import com.pricepulse.model.Store;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin dashboard figures that need grouping by day, user or store, written as plain SQL (PostgreSQL).
 * Extension usage time lives in the extension_usage table (database/migrate-telemetry.sql). A database where that
 * script has not been run yet still works: {@link #usageTracked()} is false, usage figures are empty and a heartbeat
 * is ignored. The check uses to_regclass, which never fails, so no statement errors inside a transaction.
 */
@Repository
public class AdminAnalyticsRepository {

    /** Days are counted in Pakistan time, so "today" matches the shoppers' day. */
    public static final String ZONE = "Asia/Karachi";
    private static final Duration RECHECK_MISSING_TABLE = Duration.ofMinutes(5);

    /** Made-up Sample Store prices never count in the figures about products and shops. */
    private static final String REAL_SHOP = "product_id not in (select sp.id from products sp join stores ss "
            + "on ss.id = sp.store_id where ss.domain = '" + Store.SAMPLE_DOMAIN + "')";

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private volatile boolean usageTable;
    private volatile Instant usageCheckedAt;

    @Autowired
    public AdminAnalyticsRepository(JdbcTemplate jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    AdminAnalyticsRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Does the extension_usage table exist? Once found it is remembered; if missing, asked again every 5 minutes. */
    public boolean usageTracked() {
        Instant now = clock.instant();
        if (!usageTable && (usageCheckedAt == null || usageCheckedAt.plus(RECHECK_MISSING_TABLE).isBefore(now))) {
            usageCheckedAt = now;
            usageTable = jdbc.queryForObject("select to_regclass('public.extension_usage') is not null", Boolean.class);
        }
        return usageTable;
    }

    // ---------- usage time (heartbeats) ----------

    /** Adds active seconds to the user's row of that day. */
    public void addUsage(long userId, LocalDate day, int seconds, Instant at) {
        if (!usageTracked()) {
            return;
        }
        jdbc.update("""
                insert into extension_usage (user_id, day, active_seconds, last_seen) values (?, ?, ?, ?)
                on conflict (user_id, day) do update
                  set active_seconds = extension_usage.active_seconds + excluded.active_seconds,
                      last_seen = greatest(extension_usage.last_seen, excluded.last_seen)
                """, userId, day, seconds, Timestamp.from(at));
    }

    /** user id -> { total active seconds, last heartbeat }. */
    public Map<Long, Usage> usagePerUser() {
        Map<Long, Usage> result = new HashMap<>();
        if (!usageTracked()) {
            return result;
        }
        jdbc.query("select user_id, sum(active_seconds), max(last_seen) from extension_usage group by user_id",
                (row) -> {
                    result.put(row.getLong(1), new Usage(row.getLong(2), row.getTimestamp(3).toInstant()));
                });
        return result;
    }

    public long totalUsageSeconds() {
        if (!usageTracked()) {
            return 0;
        }
        Long total = jdbc.queryForObject("select coalesce(sum(active_seconds), 0) from extension_usage", Long.class);
        return total == null ? 0 : total;
    }

    /** Users with a heartbeat after the given time ("online now"). */
    public long usersSeenSince(Instant after) {
        if (!usageTracked()) {
            return 0;
        }
        Long count = jdbc.queryForObject("select count(distinct user_id) from extension_usage where last_seen > ?",
                Long.class, Timestamp.from(after));
        return count == null ? 0 : count;
    }

    // ---------- products viewed (prices the extension sent) ----------

    /** user id -> number of different products that user's extension recorded. */
    public Map<Long, Long> productsViewedPerUser() {
        Map<Long, Long> result = new HashMap<>();
        jdbc.query("select user_id, count(distinct product_id) from price_observations where user_id is not null and "
                        + REAL_SHOP + " group by user_id",
                (row) -> {
                    result.put(row.getLong(1), row.getLong(2));
                });
        return result;
    }

    /** Different products seen by any shopper's extension. */
    public long productsViewed() {
        Long count = jdbc.queryForObject(
                "select count(distinct product_id) from price_observations where user_id is not null and " + REAL_SHOP, Long.class);
        return count == null ? 0 : count;
    }

    /** Users who used the extension since the given time: sent a price, or (if tracked) sent a heartbeat. */
    public long activeUsersSince(Instant after) {
        String sql = usageTracked()
                ? "select count(*) from (select user_id from price_observations where user_id is not null and observed_at > ? "
                  + "union select user_id from extension_usage where last_seen > ?) active"
                : "select count(distinct user_id) from price_observations where user_id is not null and observed_at > ?";
        Timestamp from = Timestamp.from(after);
        Long count = usageTracked() ? jdbc.queryForObject(sql, Long.class, from, from) : jdbc.queryForObject(sql, Long.class, from);
        return count == null ? 0 : count;
    }

    /** One row per day from the given day: active users, products viewed, usage seconds (Pakistan days). */
    public List<Day> activityByDay(LocalDate fromDay) {
        boolean usage = usageTracked();
        String sql = """
                with prices as (
                  select (observed_at at time zone '%1$s')::date as day, user_id, product_id
                  from price_observations where user_id is not null and observed_at >= ?
                ), users_per_day as (
                  select day, user_id from prices
                  %2$s
                )
                select d.day,
                       (select count(distinct u.user_id) from users_per_day u where u.day = d.day),
                       (select count(distinct p.product_id) from prices p where p.day = d.day and p.%4$s),
                       %3$s
                from generate_series(?::date, (now() at time zone '%1$s')::date, interval '1 day') as d(day)
                order by d.day
                """.formatted(ZONE,
                usage ? "union select day, user_id from extension_usage where day >= ?" : "",
                usage ? "(select coalesce(sum(e.active_seconds), 0) from extension_usage e where e.day = d.day)" : "0", REAL_SHOP);
        Timestamp start = Timestamp.from(fromDay.atStartOfDay(java.time.ZoneId.of(ZONE)).toInstant());
        Object[] args = usage ? new Object[] {start, fromDay, fromDay} : new Object[] {start, fromDay};
        return jdbc.query(sql, (row, i) -> new Day(row.getDate(1).toLocalDate(), row.getLong(2), row.getLong(3),
                row.getLong(4)), args);
    }

    /** The products shoppers' extensions recorded most since the given time. */
    public List<TopItem> topProducts(Instant after, int limit) {
        return jdbc.query("""
                select p.id, p.title, s.name, count(*) as views, count(distinct o.user_id) as viewers
                from price_observations o join products p on p.id = o.product_id join stores s on s.id = p.store_id
                where o.user_id is not null and o.observed_at > ? and o.%s
                group by p.id, p.title, s.name
                order by viewers desc, views desc, p.id
                limit ?
                """.formatted(REAL_SHOP), (row, i) -> new TopItem(row.getLong(1), row.getString(2), row.getString(3), row.getLong(4),
                row.getLong(5)), Timestamp.from(after), limit);
    }

    /** The shops shoppers used Price Pulse on most since the given time. */
    public List<TopItem> topStores(Instant after, int limit) {
        return jdbc.query("""
                select s.id, s.name, s.domain, count(distinct o.product_id) as products, count(distinct o.user_id) as viewers
                from price_observations o join products p on p.id = o.product_id join stores s on s.id = p.store_id
                where o.user_id is not null and o.observed_at > ? and o.%s
                group by s.id, s.name, s.domain
                order by products desc, viewers desc, s.id
                limit ?
                """.formatted(REAL_SHOP), (row, i) -> new TopItem(row.getLong(1), row.getString(2), row.getString(3), row.getLong(4),
                row.getLong(5)), Timestamp.from(after), limit);
    }

    /** Observation status -> count, for prices shoppers sent (ACCEPTED, FLAGGED, REJECTED). */
    public Map<String, Long> shopperPricesByStatus() {
        Map<String, Long> result = new HashMap<>();
        jdbc.query("select status, count(*) from price_observations where user_id is not null and " + REAL_SHOP + " group by status",
                (row) -> {
                    result.put(row.getString(1), row.getLong(2));
                });
        return result;
    }

    /** The products one user's extension recorded, most recent first. */
    public List<UserProduct> recentProductsOf(long userId, int limit) {
        return jdbc.query("""
                select p.id, p.title, s.name, p.url, max(o.observed_at) as last_seen, count(*) as times,
                       (select o2.price from price_observations o2 where o2.product_id = p.id and o2.user_id = ?
                        order by o2.observed_at desc limit 1) as last_price
                from price_observations o join products p on p.id = o.product_id join stores s on s.id = p.store_id
                where o.user_id = ?
                group by p.id, p.title, s.name, p.url
                order by last_seen desc
                limit ?
                """, (row, i) -> new UserProduct(row.getLong(1), row.getString(2), row.getString(3), row.getString(4),
                row.getTimestamp(5).toInstant(), row.getLong(6), row.getBigDecimal(7)), userId, userId, limit);
    }

    public record Usage(long seconds, Instant lastSeen) {
    }

    public record Day(LocalDate day, long activeUsers, long productsViewed, long usageSeconds) {
    }

    /** name: product title or store name; detail: store name or domain; count: views or products; viewers: users. */
    public record TopItem(long id, String name, String detail, long count, long viewers) {
    }

    public record UserProduct(long productId, String title, String storeName, String url, Instant lastSeen, long times,
                              java.math.BigDecimal lastPrice) {
    }
}

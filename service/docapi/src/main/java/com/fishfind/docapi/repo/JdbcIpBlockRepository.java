package com.fishfind.docapi.repo;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link IpBlockRepository} over the envfish-db scalar functions {@code dbo.IsIpBlocked} / {@code dbo.IsIpBanned}.
 *
 * <p>Resilience (1.68.1) differs from the other SQL Server repositories on purpose:
 * <ul>
 *   <li>its own {@code ipBlockBreaker}, not the shared {@code sqlBreaker}: this is the busiest SQL call and its caller
 *       lets the visitor in on a failure, so it must not close the other endpoints (it did, 2026-12-19..22);</li>
 *   <li>the fallback is on {@code @Retry}. The retry is the outer aspect, so a fallback on {@code @CircuitBreaker}
 *       would hand it a plain RuntimeException, which is never retried.</li>
 * </ul>
 */
public class JdbcIpBlockRepository implements IpBlockRepository {

    static final String BLOCKED_SQL = "SELECT CAST(dbo.IsIpBlocked(?) AS int)";
    static final String BANNED_SQL = "SELECT CAST(dbo.IsIpBanned(?) AS int)";

    private final JdbcTemplate jdbc;

    public JdbcIpBlockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Retry(name = "sqlRetry", fallbackMethod = "blockedFallback")
    @CircuitBreaker(name = "ipBlockBreaker")
    public boolean blocked(String ip, boolean cloud) {
        Integer v = jdbc.queryForObject(cloud ? BLOCKED_SQL : BANNED_SQL, Integer.class, ip);
        return v != null && v == 1;
    }

    /** Never answer "not blocked" on a failure: the caller decides (the website fails open, as its SQL path did). */
    @SuppressWarnings("unused")
    public boolean blockedFallback(String ip, boolean cloud, Throwable ex) {
        throw new RuntimeException("SQL ip-block query failed", ex);
    }
}

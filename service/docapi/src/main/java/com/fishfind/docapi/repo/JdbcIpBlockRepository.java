package com.fishfind.docapi.repo;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@link IpBlockRepository} over the envfish-db scalar functions {@code dbo.IsIpBlocked} / {@code dbo.IsIpBanned}. */
public class JdbcIpBlockRepository implements IpBlockRepository {

    static final String BLOCKED_SQL = "SELECT CAST(dbo.IsIpBlocked(?) AS int)";
    static final String BANNED_SQL = "SELECT CAST(dbo.IsIpBanned(?) AS int)";

    private final JdbcTemplate jdbc;

    public JdbcIpBlockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "blockedFallback")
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

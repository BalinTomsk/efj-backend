package com.fishfind.docapi.repo;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Push devices on {@code dbo.push_device} through {@code sp_push_device_set} and {@code sp_push_device_remove}, guarded
 * by the shared {@code sqlBreaker}. Both procedures answer a repeated call the same way, so both calls may retry.
 * The token must never reach a log: no exception message here names it.
 */
public class JdbcPushDeviceRepository implements PushDeviceRepository {

    static final String SET_SQL = "SET NOCOUNT ON; DECLARE @r INT; "
            + "EXEC dbo.sp_push_device_set @userid = ?, @token = ?, @result = @r OUTPUT; SELECT @r AS r;";

    static final String REMOVE_SQL = "SET NOCOUNT ON; DECLARE @r INT; "
            + "EXEC dbo.sp_push_device_remove @userid = ?, @token = ?, @result = @r OUTPUT; SELECT @r AS r;";

    private final JdbcTemplate jdbc;

    public JdbcPushDeviceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "setFallback")
    public int set(String userId, String token) {
        Integer r = jdbc.queryForObject(SET_SQL, Integer.class, userId, token);
        return r == null ? INVALID : r;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "removeFallback")
    public void remove(String userId, String token) {
        jdbc.queryForObject(REMOVE_SQL, Integer.class, userId, token);
    }

    @SuppressWarnings("unused")
    public int setFallback(String userId, String token, Throwable ex) {
        throw new RuntimeException("SQL push device registration failed", ex);
    }

    @SuppressWarnings("unused")
    public void removeFallback(String userId, String token, Throwable ex) {
        throw new RuntimeException("SQL push device removal failed", ex);
    }
}

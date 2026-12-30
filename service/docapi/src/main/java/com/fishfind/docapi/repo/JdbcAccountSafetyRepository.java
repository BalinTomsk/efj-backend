package com.fishfind.docapi.repo;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code dbo.sp_account_deletion_request} and {@code dbo.sp_content_report_add} (envfish-db), guarded by the shared
 * {@code sqlBreaker}. Both answer with a result code instead of failing, so a caller mistake never counts against the
 * breaker.
 */
public class JdbcAccountSafetyRepository implements AccountSafetyRepository {

    static final String DELETION_SQL = "SET NOCOUNT ON; DECLARE @r INT; "
            + "EXEC dbo.sp_account_deletion_request @userid = ?, @source = 'app', @result = @r OUTPUT; "
            + "SELECT @r AS r;";

    static final String REPORT_SQL = "SET NOCOUNT ON; DECLARE @r INT; "
            + "EXEC dbo.sp_content_report_add @kind = ?, @target = ?, @userid = ?, @reason = ?, @author = ?, @result = @r OUTPUT; "
            + "SELECT @r AS r;";

    private final JdbcTemplate jdbc;

    public JdbcAccountSafetyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "requestDeletionFallback")
    public int requestDeletion(String userId) {
        Integer r = jdbc.queryForObject(DELETION_SQL, Integer.class, userId);
        if (r == null) {
            throw new IllegalStateException("sp_account_deletion_request returned no result");
        }
        return r;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "reportFallback")
    public int report(int kind, String targetId, String userId, String reason, boolean author) {
        Integer r = jdbc.queryForObject(REPORT_SQL, Integer.class, kind, targetId, userId, reason, author);
        if (r == null) {
            throw new IllegalStateException("sp_content_report_add returned no result");
        }
        return r;
    }

    @SuppressWarnings("unused")
    public int requestDeletionFallback(String userId, Throwable ex) {
        throw new RuntimeException("SQL account deletion request failed", ex);
    }

    @SuppressWarnings("unused")
    public int reportFallback(int kind, String targetId, String userId, String reason, boolean author, Throwable ex) {
        throw new RuntimeException("SQL content report failed for " + targetId, ex);
    }
}

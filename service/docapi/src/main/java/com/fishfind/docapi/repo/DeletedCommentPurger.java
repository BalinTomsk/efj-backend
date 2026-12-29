package com.fishfind.docapi.repo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Removes for good the water-body comments that were deleted more than {@value #KEEP_DAYS} days ago
 * ({@code dbo.sp_lake_comment_purge}, envfish-db), as the privacy policy promises.
 *
 * <p>Runs 2 minutes after the start and then every 6 hours, not at a fixed hour, so a restart can delay a run but never
 * skip a day. The procedure may run any number of times. It is called without the shared {@code sqlBreaker} on purpose:
 * a failed run must not count against the live endpoints. It is logged and the next run catches up.
 */
public class DeletedCommentPurger {

    private static final Logger log = LoggerFactory.getLogger(DeletedCommentPurger.class);

    static final int KEEP_DAYS = 30;
    static final long FIRST_RUN_MS = 2 * 60 * 1000L;
    static final long INTERVAL_MS = 6 * 60 * 60 * 1000L;

    static final String PURGE_SQL = "SET NOCOUNT ON; DECLARE @n INT; "
            + "EXEC dbo.sp_lake_comment_purge @olderThanDays = ?, @deleted = @n OUTPUT; "
            + "SELECT @n AS n;";

    private final JdbcTemplate jdbc;

    public DeletedCommentPurger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelay = FIRST_RUN_MS, fixedDelay = INTERVAL_MS)
    public void purge() {
        try {
            Integer removed = jdbc.queryForObject(PURGE_SQL, Integer.class, KEEP_DAYS);
            log.info("Deleted-comment purge: {} water-body comments deleted over {} days ago removed", removed, KEEP_DAYS);
        } catch (RuntimeException ex) {
            log.warn("Deleted-comment purge failed; the next run is in 6 hours", ex);
        }
    }
}

package com.fishfind.docapi.repo;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link DeletedCommentPurger}: calls the procedure with 30 days, and a failed run never escapes the scheduler. */
class DeletedCommentPurgerTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DeletedCommentPurger purger = new DeletedCommentPurger(jdbc);

    @Test
    void purgesCommentsDeletedMoreThan30DaysAgo() {
        when(jdbc.queryForObject(DeletedCommentPurger.PURGE_SQL, Integer.class, 30)).thenReturn(4);

        purger.purge();

        assertThat(DeletedCommentPurger.PURGE_SQL).contains("dbo.sp_lake_comment_purge");
        verify(jdbc).queryForObject(DeletedCommentPurger.PURGE_SQL, Integer.class, 30);
    }

    @Test
    void aFailedRunWaitsForTheNextOne() {
        when(jdbc.queryForObject(DeletedCommentPurger.PURGE_SQL, Integer.class, 30))
                .thenThrow(new DataAccessResourceFailureException("down"))
                .thenReturn(0);

        purger.purge();     // must not throw
        purger.purge();
    }

    @Test
    void runsSoonAfterTheStartAndThenSeveralTimesADay() throws Exception {
        Scheduled s = DeletedCommentPurger.class.getMethod("purge").getAnnotation(Scheduled.class);

        assertThat(Duration.ofMillis(s.initialDelay())).isEqualTo(Duration.ofMinutes(2));
        assertThat(Duration.ofMillis(s.fixedDelay())).isEqualTo(Duration.ofHours(6));
    }
}

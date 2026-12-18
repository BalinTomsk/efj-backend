package com.fishfind.docapi.repo;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@link JdbcIpBlockRepository}, {@link CachingIpBlockRepository}, {@link InMemoryIpBlockRepository} (1.59.0). */
class IpBlockRepositoryTest {

    @Test
    void jdbcPicksTheFunctionByMode() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(eq(JdbcIpBlockRepository.BLOCKED_SQL), eq(Integer.class), eq("1.2.3.4"))).thenReturn(1);
        when(jdbc.queryForObject(eq(JdbcIpBlockRepository.BANNED_SQL), eq(Integer.class), eq("1.2.3.4"))).thenReturn(0);
        JdbcIpBlockRepository repo = new JdbcIpBlockRepository(jdbc);
        assertThat(repo.blocked("1.2.3.4", true)).isTrue();
        assertThat(repo.blocked("1.2.3.4", false)).isFalse();
    }

    @Test
    void cacheHoldsEachAnswerFiveMinutesPerModeAndDoesNotStoreAFailure() {
        AtomicInteger calls = new AtomicInteger();
        AtomicLong now = new AtomicLong(1_000_000L);
        boolean[] fail = {false};
        IpBlockRepository delegate = (ip, cloud) -> {
            calls.incrementAndGet();
            if (fail[0]) {
                throw new IllegalStateException("db down");
            }
            return ip.equals("6.6.6.6") && cloud;
        };
        CachingIpBlockRepository cache = new CachingIpBlockRepository(delegate, clock(now));

        assertThat(cache.blocked("6.6.6.6", true)).isTrue();
        assertThat(cache.blocked("6.6.6.6", true)).isTrue();
        assertThat(cache.blocked("6.6.6.6", false)).isFalse();
        assertThat(calls.get()).isEqualTo(2);

        now.addAndGet(CachingIpBlockRepository.TTL_MILLIS + 1);
        fail[0] = true;
        assertThatThrownBy(() -> cache.blocked("6.6.6.6", true)).isInstanceOf(IllegalStateException.class);
        fail[0] = false;
        assertThat(cache.blocked("6.6.6.6", true)).isTrue();
        assertThat(calls.get()).isEqualTo(4);
    }

    @Test
    void withoutADatabaseNothingIsBlocked() {
        assertThat(new InMemoryIpBlockRepository().blocked("6.6.6.6", true)).isFalse();
    }

    private static Clock clock(AtomicLong now) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
    }
}

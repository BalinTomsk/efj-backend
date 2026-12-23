package com.fishfind.docapi;

import com.fishfind.docapi.repo.IpBlockRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * The ban check must never take the other SQL Server endpoints down with it, and a deadlock must be retried.
 *
 * <p>Production, 2026-12-19 to 2026-12-22: 534 ban checks were SQL Server deadlock victims. Each counted against the
 * shared {@code sqlBreaker}, which opened and refused 244 calls of other endpoints (river viewer, fishing,
 * regulations, fish viewer) while the database was healthy. None was retried: the breaker sits inside the retry, and
 * its fallback had already turned the deadlock into a plain RuntimeException, which is not on the retry list.
 */
@SpringBootTest
@ActiveProfiles({"test", "jdbc"})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:docapi-ipblock-test;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "docapi.waterlist.warmup=false",
        "csnews.url=http://127.0.0.1:1",
        "env.url=http://127.0.0.1:1"
})
class IpBlockResilienceTest {

    private static final String IP = "192.0.2.1";

    @MockBean
    private JdbcTemplate jdbc;

    /** The proxied SQL repository, without the 5-minute cache in front of it. */
    @Autowired
    @Qualifier("jdbcIpBlockRepository")
    private IpBlockRepository repository;

    @Autowired
    private CircuitBreakerRegistry breakers;

    @BeforeEach
    void closeEveryBreaker() {
        breakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    @Test
    void aDeadlockVictimIsRetried() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any()))
                .thenThrow(new CannotAcquireLockException("deadlock victim"))
                .thenReturn(1);
        assertThat(repository.blocked(IP, true)).isTrue();
    }

    @Test
    void deadlocksOpenNoBreaker() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any()))
                .thenThrow(new CannotAcquireLockException("deadlock victim"));
        failTwentyTimes();
        assertThat(breakers.getAllCircuitBreakers())
                .allSatisfy(b -> assertThat(b.getState()).as(b.getName()).isEqualTo(CircuitBreaker.State.CLOSED));
    }

    @Test
    void anUnreachableDatabaseOpensOnlyTheBanChecksOwnBreaker() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any()))
                .thenThrow(new DataAccessResourceFailureException("connect failed"));
        failTwentyTimes();
        assertThat(breakers.circuitBreaker("sqlBreaker").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breakers.circuitBreaker("ipBlockBreaker").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    /** Whatever the cause, the caller gets the same error and decides itself (the website lets the visitor in). */
    private void failTwentyTimes() {
        for (int i = 0; i < 20; i++) {
            assertThatThrownBy(() -> repository.blocked(IP, true))
                    .isExactlyInstanceOf(RuntimeException.class).hasMessage("SQL ip-block query failed");
        }
    }
}

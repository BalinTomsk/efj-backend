package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link JdbcHomeRepository}, {@link CachingHomeRepository}, {@link InMemoryHomeRepository} (1.61.0). */
class HomeRepositoryTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void lakeNameIsTheTopRankedSearchRow() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(eq(JdbcHomeRepository.LAKE_SQL), any(RowMapper.class), eq("L1"))).thenReturn(List.of("Lake One"));
        when(jdbc.query(eq(JdbcHomeRepository.LAKE_SQL), any(RowMapper.class), eq("L2"))).thenReturn(List.of());
        JdbcHomeRepository repo = new JdbcHomeRepository(jdbc, mapper);
        assertThat(repo.lakeName("L1")).contains("Lake One");
        assertThat(repo.lakeName("L2")).isEmpty();
    }

    @Test
    void latestCatchWithAPhotoIdCarriesThePhotoRowsBytes() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(JdbcHomeRepository.CATCH_SQL, String.class)).thenReturn(
                "{\"catch_memo_id\":\"M\",\"catch_memo_photo_id\":\"P\",\"lake_name\":\"X\",\"catch_memo_photo_pic\":null}");
        when(jdbc.queryForObject(JdbcHomeRepository.CATCH_PHOTO_SQL, byte[].class, "M", "P")).thenReturn(new byte[]{1, 2, 3});
        ObjectNode card = new JdbcHomeRepository(jdbc, mapper).latestCatch().orElseThrow();
        assertThat(card.get("lake_name").asText()).isEqualTo("X");
        assertThat(card.get("catch_memo_photo_pic").asText()).isEqualTo(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}));
    }

    @Test
    void latestCatchWithoutAPhotoIdKeepsTheEmbeddedBytesAndNoCatchIsEmpty() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(JdbcHomeRepository.CATCH_SQL, String.class))
                .thenReturn("{\"catch_memo_id\":\"M\",\"catch_memo_photo_id\":null,\"catch_memo_photo_pic\":\"AQID\"}")
                .thenReturn(null);
        JdbcHomeRepository repo = new JdbcHomeRepository(jdbc, mapper);
        assertThat(repo.latestCatch().orElseThrow().get("catch_memo_photo_pic").asText()).isEqualTo("AQID");
        assertThat(repo.latestCatch()).isEmpty();
        verify(jdbc, never()).queryForObject(eq(JdbcHomeRepository.CATCH_PHOTO_SQL), eq(byte[].class), any(), any());
    }

    @Test
    void cacheHoldsAnswersAndMissesFiveMinutesAndDoesNotStoreAFailure() {
        AtomicInteger calls = new AtomicInteger();
        AtomicLong now = new AtomicLong(1_000_000L);
        boolean[] fail = {false};
        HomeRepository delegate = new HomeRepository() {
            @Override public Optional<String> lakeName(String id) {
                calls.incrementAndGet();
                if (fail[0]) {
                    throw new IllegalStateException("db down");
                }
                return id.equals("known") ? Optional.of("Name") : Optional.empty();
            }
            @Override public Optional<ObjectNode> fish(String id) {
                calls.incrementAndGet();
                return Optional.of(new ObjectMapper().createObjectNode().put("fish_name", "Pike"));
            }
            @Override public Optional<ObjectNode> latestCatch() {
                calls.incrementAndGet();
                return Optional.empty();
            }
        };
        CachingHomeRepository cache = new CachingHomeRepository(delegate, clock(now));

        assertThat(cache.lakeName("known")).contains("Name");
        assertThat(cache.lakeName("known")).contains("Name");
        assertThat(cache.lakeName("unknown")).isEmpty();
        assertThat(cache.lakeName("unknown")).isEmpty();
        cache.fish("f").orElseThrow().put("fish_name", "changed by a caller");
        assertThat(cache.fish("f").orElseThrow().get("fish_name").asText()).isEqualTo("Pike");
        assertThat(cache.latestCatch()).isEmpty();
        assertThat(cache.latestCatch()).isEmpty();
        assertThat(calls.get()).isEqualTo(4);

        now.addAndGet(CachingHomeRepository.TTL_MILLIS + 1);
        fail[0] = true;
        assertThatThrownBy(() -> cache.lakeName("known")).isInstanceOf(IllegalStateException.class);
        fail[0] = false;
        assertThat(cache.lakeName("known")).contains("Name");
        assertThat(calls.get()).isEqualTo(6);
    }

    @Test
    void withoutADatabaseThereIsNothing() {
        InMemoryHomeRepository repo = new InMemoryHomeRepository();
        assertThat(repo.lakeName("x")).isEmpty();
        assertThat(repo.fish("x")).isEmpty();
        assertThat(repo.latestCatch()).isEmpty();
    }

    private static Clock clock(AtomicLong now) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
    }
}

package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link JdbcWaterListQueryRepository}, {@link CachingWaterListQueryRepository}, {@link InMemoryWaterListQueryRepository} (1.58.0). */
class WaterListRepositoryTest {

    private final ObjectMapper om = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private JdbcTemplate jdbcAnswering(String sql, String json, PreparedStatement ps) throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn(json);
        when(jdbc.query(eq(sql), any(PreparedStatementSetter.class), any(RowMapper.class))).thenAnswer(inv -> {
            ((PreparedStatementSetter) inv.getArgument(1)).setValues(ps);
            return Collections.singletonList(((RowMapper<String>) inv.getArgument(2)).mapRow(rs, 0));
        });
        return jdbc;
    }

    @Test
    void pageBindsEveryArgumentInOrderAndParsesTheDocument() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        JdbcTemplate jdbc = jdbcAnswering(JdbcWaterListQueryRepository.PAGE_SQL,
                "{\"items\":[{\"num\":26,\"lake_name\":\"Ash River\"}]}", ps);

        JsonNode doc = new JdbcWaterListQueryRepository(jdbc, om).page("CA", "ON", 2, "A", 1);

        assertThat(doc.at("/items/0/lake_name").asText()).isEqualTo("Ash River");
        verify(ps).setString(1, "CA");
        verify(ps).setString(2, "ON");
        verify(ps).setInt(3, 2);
        verify(ps).setNString(4, "A");
        verify(ps).setInt(5, 1);
    }

    @Test
    void searchAndNearBindTheirArguments() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        JdbcTemplate jdbc = jdbcAnswering(JdbcWaterListQueryRepository.SEARCH_SQL, "{\"items\":[]}", ps);
        assertThat(new JdbcWaterListQueryRepository(jdbc, om).search("Tim Lake").get("items").isEmpty()).isTrue();
        verify(ps).setNString(1, "Tim Lake");

        PreparedStatement ps2 = mock(PreparedStatement.class);
        JdbcTemplate jdbc2 = jdbcAnswering(JdbcWaterListQueryRepository.NEAR_SQL, "{\"items\":[]}", ps2);
        new JdbcWaterListQueryRepository(jdbc2, om).near(52.6451, -90.3665, 20);
        verify(ps2).setDouble(1, 52.6451);
        verify(ps2).setDouble(2, -90.3665);
        verify(ps2).setDouble(3, 20);
    }

    @Test
    void aNullFunctionResultIsNull() throws Exception {
        JdbcTemplate jdbc = jdbcAnswering(JdbcWaterListQueryRepository.LAST_EDITED_SQL, null, mock(PreparedStatement.class));
        assertThat(new JdbcWaterListQueryRepository(jdbc, om).lastEdited()).isNull();
    }

    @Test
    void cacheNeverExpiresAndKeepsKeysApart() {
        AtomicInteger calls = new AtomicInteger();
        WaterListQueryRepository delegate = new InMemoryWaterListQueryRepository(om) {
            @Override
            public JsonNode page(String country, String state, int locType, String letter, int page) {
                calls.incrementAndGet();
                return super.page(country, state, locType, letter, page);
            }

            @Override
            public JsonNode search(String query) {
                calls.incrementAndGet();
                return super.search(query);
            }
        };
        AtomicLong now = new AtomicLong(1_000_000L);
        CachingWaterListQueryRepository cache = new CachingWaterListQueryRepository(delegate, clock(now));

        cache.page("CA", "ON", 1, "A", 1);
        cache.page("CA", "ON", 1, "A", 1);
        cache.page("CA", "ON", 1, "B", 1);
        cache.page("CA", "ON", 1, "A", 0);
        assertThat(calls.get()).isEqualTo(3);

        cache.search("Tim Lake");
        cache.search("tim lake");
        assertThat(calls.get()).isEqualTo(4);

        // the list never expires: a year later the same key is still served from memory
        now.addAndGet(365L * 24 * 3600 * 1000);
        cache.page("CA", "ON", 1, "A", 1);
        cache.page("US", "NY", 1, "A", 1);
        cache.page("CA", "ON", 1, "A", 1);
        cache.page("US", "NY", 1, "A", 1);
        assertThat(calls.get()).isEqualTo(5);
    }

    @Test
    void warmupLoadsTheBarAndPageOneOfEveryLetterAndSurvivesAFailure() throws Exception {
        java.util.List<String> pages = new java.util.ArrayList<>();
        JsonNode bar = om.readTree("{\"letters\":[\"A\",\"b\",\"C\",\"\"]}");
        WaterListQueryRepository delegate = new InMemoryWaterListQueryRepository(om) {
            @Override
            public JsonNode letters(String country, String state, int locType) {
                if (country.equals("US")) {
                    throw new IllegalStateException("db down");
                }
                return bar;
            }

            @Override
            public JsonNode page(String country, String state, int locType, String letter, int page) {
                pages.add(country + state + locType + letter + page);
                return super.page(country, state, locType, letter, page);
            }
        };
        CachingWaterListQueryRepository cache = new CachingWaterListQueryRepository(delegate);

        int ok = WaterListWarmup.warm(cache, WaterListWarmup.DEFAULT_VIEWS);

        // CA: bar + A, B, C; US: the bar failed, page 1 of "A" (the page's first view) is still loaded
        assertThat(pages).containsExactly("CAON1A1", "CAON1B1", "CAON1C1", "USNY1A1");
        assertThat(ok).isEqualTo(5);
        cache.page("US", "NY", 1, "A", 1);
        assertThat(pages).hasSize(4);
    }

    @Test
    void lastEditedIsHeldForAMinuteAndAMissIsNotStored() {
        AtomicInteger calls = new AtomicInteger();
        AtomicLong now = new AtomicLong(1_000_000L);
        String[] id = {null};
        WaterListQueryRepository delegate = new InMemoryWaterListQueryRepository(om) {
            @Override
            public JsonNode lastEdited() {
                calls.incrementAndGet();
                return id[0] == null ? null : om.createObjectNode().put("lake_id", id[0]);
            }
        };
        CachingWaterListQueryRepository cache = new CachingWaterListQueryRepository(delegate, clock(now));

        assertThat(cache.lastEdited()).isNull();
        id[0] = "A";
        assertThat(cache.lastEdited().get("lake_id").asText()).isEqualTo("A");
        id[0] = "B";
        assertThat(cache.lastEdited().get("lake_id").asText()).isEqualTo("A");
        assertThat(calls.get()).isEqualTo(2);

        now.addAndGet(CachingWaterListQueryRepository.LAST_EDITED_TTL_MILLIS + 1);
        assertThat(cache.lastEdited().get("lake_id").asText()).isEqualTo("B");
    }

    @Test
    void withoutADatabaseEveryListIsEmpty() {
        InMemoryWaterListQueryRepository mem = new InMemoryWaterListQueryRepository(om);
        assertThat(mem.letters("CA", "ON", 1).get("letters").isEmpty()).isTrue();
        assertThat(mem.page("CA", "ON", 1, "A", 0).get("items").isEmpty()).isTrue();
        assertThat(mem.near(1, 2, 3).get("items").isEmpty()).isTrue();
        assertThat(mem.lastEdited()).isNull();
    }

    private static Clock clock(AtomicLong now) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
    }
}

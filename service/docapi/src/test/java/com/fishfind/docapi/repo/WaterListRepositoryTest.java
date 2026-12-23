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

    @Test
    void browseBindsThePagesArgumentOrderAndLowerCasesTheLakeId() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        JdbcTemplate jdbc = jdbcAnswering(JdbcWaterListQueryRepository.BROWSE_SQL,
                "[{\"num\":1,\"lake_name\":\"Ash River\",\"lake_id\":\"A6C730DF-2892-E811-9104-00155D007B12\",\"itg\":30}]", ps);

        JsonNode doc = new JdbcWaterListQueryRepository(jdbc, om).browse("CA", "ON", 2, "A", true, false, 3);

        assertThat(doc.at("/items/0/lake_name").asText()).isEqualTo("Ash River");
        assertThat(doc.at("/items/0/lake_id").asText()).isEqualTo("a6c730df-2892-e811-9104-00155d007b12");
        assertThat(doc.at("/items/0/itg").asInt()).isEqualTo(30);
        // fn_river_list(@state, @country, @river, @section, @monitor, @fish, @page)
        verify(ps).setString(1, "ON");
        verify(ps).setString(2, "CA");
        verify(ps).setInt(3, 2);
        verify(ps).setNString(4, "A");
        verify(ps).setBoolean(5, true);
        verify(ps).setBoolean(6, false);
        verify(ps).setInt(7, 3);
    }

    @Test
    void browseWithNoRowIsAnEmptyList() throws Exception {
        JdbcTemplate jdbc = jdbcAnswering(JdbcWaterListQueryRepository.BROWSE_SQL, null, mock(PreparedStatement.class));
        JsonNode doc = new JdbcWaterListQueryRepository(jdbc, om).browse("US", "NY", 2, "$", false, true, 0);
        assertThat(doc.get("items").isArray()).isTrue();
        assertThat(doc.get("items").isEmpty()).isTrue();
    }

    @Test
    void browseLettersAndStatesAreFlattenedToStrings() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);
        JdbcTemplate jdbc = jdbcAnswering(JdbcWaterListQueryRepository.BROWSE_LETTERS_SQL,
                "[{\"symbol\":\"1\"},{\"symbol\":\"A\"},{\"symbol\":\" \"}]", ps);
        JsonNode letters = new JdbcWaterListQueryRepository(jdbc, om).browseLetters("CA", "ON", 2, false, true);
        assertThat(letters.get("letters").toString()).isEqualTo("[\"1\",\"A\"]");
        verify(ps).setString(1, "ON");
        verify(ps).setString(2, "CA");
        verify(ps).setInt(3, 2);
        verify(ps).setBoolean(4, false);
        verify(ps).setBoolean(5, true);

        PreparedStatement ps2 = mock(PreparedStatement.class);
        JdbcTemplate jdbc2 = jdbcAnswering(JdbcWaterListQueryRepository.STATES_SQL,
                "[{\"Value\":\"QC\"},{\"Value\":\"ON\"}]", ps2);
        JsonNode states = new JdbcWaterListQueryRepository(jdbc2, om).states("CA");
        // the order SQL Server returned, as the page showed it
        assertThat(states.get("states").toString()).isEqualTo("[\"QC\",\"ON\"]");
        verify(ps2).setString(1, "CA");
    }

    @Test
    void browseCacheKeepsEveryFilterApart() {
        AtomicInteger calls = new AtomicInteger();
        WaterListQueryRepository delegate = new InMemoryWaterListQueryRepository(om) {
            @Override
            public JsonNode browse(String country, String state, int locType, String letter, boolean monitor,
                                   boolean fish, int page) {
                calls.incrementAndGet();
                return super.browse(country, state, locType, letter, monitor, fish, page);
            }

            @Override
            public JsonNode browseLetters(String country, String state, int locType, boolean monitor, boolean fish) {
                calls.incrementAndGet();
                return super.browseLetters(country, state, locType, monitor, fish);
            }

            @Override
            public JsonNode states(String country) {
                calls.incrementAndGet();
                return super.states(country);
            }
        };
        CachingWaterListQueryRepository cache = new CachingWaterListQueryRepository(delegate);

        cache.browse("CA", "ON", 2, "A", false, false, 0);
        cache.browse("CA", "ON", 2, "A", false, false, 0);
        cache.browse("CA", "ON", 2, "A", false, true, 0);
        cache.browse("CA", "ON", 2, "A", true, false, 0);
        cache.browse("CA", "ON", 2, "A", false, false, 1);
        assertThat(calls.get()).isEqualTo(4);

        cache.browseLetters("CA", "ON", 2, false, false);
        cache.browseLetters("CA", "ON", 2, false, false);
        cache.browseLetters("CA", "ON", 2, false, true);
        cache.states("CA");
        cache.states("CA");
        cache.states("US");
        assertThat(calls.get()).isEqualTo(8);
    }

    @Test
    void browseWarmupLoadsEveryMenuTileOpeningPageForTheDefaultState() {
        java.util.List<String> loads = new java.util.ArrayList<>();
        WaterListQueryRepository delegate = new InMemoryWaterListQueryRepository(om) {
            @Override
            public JsonNode states(String country) {
                loads.add("states" + country);
                com.fasterxml.jackson.databind.node.ObjectNode doc = om.createObjectNode();
                if (country.equals("US")) {
                    doc.putArray("states").add("AK").add("NY");
                } else {
                    doc.putArray("states").add("QC").add("ON");
                }
                return doc;
            }

            @Override
            public JsonNode browseLetters(String country, String state, int locType, boolean monitor, boolean fish) {
                loads.add("bar" + country + state + locType + monitor + fish);
                return super.browseLetters(country, state, locType, monitor, fish);
            }

            @Override
            public JsonNode browse(String country, String state, int locType, String letter, boolean monitor,
                                   boolean fish, int page) {
                loads.add("page" + country + state + locType + letter + page);
                return super.browse(country, state, locType, letter, monitor, fish, page);
            }
        };

        int ok = WaterListWarmup.warmBrowse(new CachingWaterListQueryRepository(delegate));

        // CA opens on ON whatever the list order; US on the first state listed. Each menu tile (lakes, rivers,
        // creeks, canals, reservoirs) opens on "All" (letter $), page 0 - the page sends exactly that first.
        java.util.List<String> expected = new java.util.ArrayList<>();
        for (String[] cs : new String[][] {{"CA", "ON"}, {"US", "AK"}}) {
            expected.add("states" + cs[0]);
            for (int t : new int[] {1, 2, 64, 128, 8192}) {
                expected.add("bar" + cs[0] + cs[1] + t + "falsefalse");
                expected.add("page" + cs[0] + cs[1] + t + "$0");
            }
        }
        assertThat(loads).containsExactlyElementsOf(expected);
        assertThat(ok).isEqualTo(22);
    }

    private static Clock clock(AtomicLong now) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
    }
}

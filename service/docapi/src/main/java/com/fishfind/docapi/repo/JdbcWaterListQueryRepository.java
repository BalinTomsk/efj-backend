package com.fishfind.docapi.repo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Locale;

/**
 * SQL Server backing of {@link WaterListQueryRepository} (1.58.0): one JSON function per method, each a wrapper of the
 * object {@code Editor/WindshieldListCA.aspx} used to query directly (see {@code envfish-db} {@code script02_Funct.sql},
 * tests {@code unit_test@WaterList.sql}). Guarded by {@code sqlRetry} + {@code sqlBreaker} like every other SQL
 * Server repository. {@link CachingWaterListQueryRepository} sits in front of it.
 */
public class JdbcWaterListQueryRepository implements WaterListQueryRepository {

    static final String LETTERS_SQL = "SELECT dbo.fn_water_list_letters_json(?, ?, ?)";
    static final String PAGE_SQL = "SELECT dbo.fn_water_list_json(?, ?, ?, ?, ?)";
    static final String SEARCH_SQL = "SELECT dbo.fn_water_list_search_json(?)";
    static final String NEAR_SQL = "SELECT dbo.fn_water_list_near_json(?, ?, ?)";
    static final String LAST_EDITED_SQL = "SELECT dbo.fn_lake_last_edited_json()";

    /*
     * 1.60.0, Resources/RscRiverList.aspx: the very table-valued functions that page queried itself, wrapped in FOR JSON
     * here (no database change). Columns and argument order are the page's: fn_river_list(@state, @country, @river,
     * @section, @monitor, @fish, @page), fn_river_sym(@state, @country, @river, '$', @monitor, @fish),
     * fn_resource_state(@country). Each answers one JSON array, or NULL when there is no row.
     */
    static final String BROWSE_SQL = "SELECT (SELECT num, lake_name, alt_Name AS alt_name, [description], source_name,"
            + " mouth_name, lake_id, IsFish AS isFish, isWell, noFish, source_lat, source_lon, country, state, guidloc,"
            + " reviewed, itg FROM dbo.fn_river_list(?, ?, ?, ?, ?, ?, ?) ORDER BY num FOR JSON PATH, INCLUDE_NULL_VALUES)";
    static final String BROWSE_LETTERS_SQL = "SELECT (SELECT DISTINCT symbol FROM dbo.fn_river_sym(?, ?, ?, N'$', ?, ?)"
            + " WHERE symbol IS NOT NULL ORDER BY symbol FOR JSON PATH)";
    static final String STATES_SQL = "SELECT (SELECT Value FROM dbo.fn_resource_state(?) FOR JSON PATH)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcWaterListQueryRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "lettersFallback")
    public JsonNode letters(String country, String state, int locType) {
        return single(LETTERS_SQL, ps -> {
            ps.setString(1, country);
            ps.setString(2, state);
            ps.setInt(3, locType);
        });
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "pageFallback")
    public JsonNode page(String country, String state, int locType, String letter, int page) {
        return single(PAGE_SQL, ps -> {
            ps.setString(1, country);
            ps.setString(2, state);
            ps.setInt(3, locType);
            ps.setNString(4, letter);
            ps.setInt(5, page);
        });
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "searchFallback")
    public JsonNode search(String query) {
        return single(SEARCH_SQL, ps -> ps.setNString(1, query));
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "nearFallback")
    public JsonNode near(double lat, double lon, double radiusKm) {
        return single(NEAR_SQL, ps -> {
            ps.setDouble(1, lat);
            ps.setDouble(2, lon);
            ps.setDouble(3, radiusKm);
        });
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "lastEditedFallback")
    public JsonNode lastEdited() {
        return single(LAST_EDITED_SQL, ps -> { });
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "browseFallback")
    public JsonNode browse(String country, String state, int locType, String letter, boolean monitor, boolean fish,
                           int page) {
        JsonNode rows = single(BROWSE_SQL, ps -> {
            ps.setString(1, state);
            ps.setString(2, country);
            ps.setInt(3, locType);
            ps.setNString(4, letter);
            ps.setBoolean(5, monitor);
            ps.setBoolean(6, fish);
            ps.setInt(7, page);
        });
        ObjectNode doc = objectMapper.createObjectNode();
        ArrayNode items = doc.putArray("items");
        if (rows != null && rows.isArray()) {
            for (JsonNode row : rows) {
                // FOR JSON writes a uniqueidentifier in upper case; the page always showed (and linked) it in lower case.
                if (row instanceof ObjectNode o && o.hasNonNull("lake_id")) {
                    o.put("lake_id", o.get("lake_id").asText().toLowerCase(Locale.ROOT));
                }
                items.add(row);
            }
        }
        return doc;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "browseLettersFallback")
    public JsonNode browseLetters(String country, String state, int locType, boolean monitor, boolean fish) {
        JsonNode rows = single(BROWSE_LETTERS_SQL, ps -> {
            ps.setString(1, state);
            ps.setString(2, country);
            ps.setInt(3, locType);
            ps.setBoolean(4, monitor);
            ps.setBoolean(5, fish);
        });
        return column(rows, "symbol", "letters");
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "statesFallback")
    public JsonNode states(String country) {
        return column(single(STATES_SQL, ps -> ps.setString(1, country)), "Value", "states");
    }

    /** {@code [{"col":"A"},...]} (or null) -> {@code {"key":["A",...]}}, blanks and trailing spaces dropped. */
    private JsonNode column(JsonNode rows, String col, String key) {
        ObjectNode doc = objectMapper.createObjectNode();
        ArrayNode out = doc.putArray(key);
        if (rows != null && rows.isArray()) {
            for (JsonNode row : rows) {
                String v = row.path(col).asText("").trim();
                if (!v.isEmpty()) {
                    out.add(v);
                }
            }
        }
        return doc;
    }

    private JsonNode single(String sql, PreparedStatementSetter setter) {
        List<String> rows = jdbc.query(sql, setter, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("water-list function returned malformed JSON", ex);
        }
    }

    @SuppressWarnings("unused")
    public JsonNode lettersFallback(String country, String state, int locType, Throwable ex) {
        throw new RuntimeException("SQL water-list letters query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode pageFallback(String country, String state, int locType, String letter, int page, Throwable ex) {
        throw new RuntimeException("SQL water-list page query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode searchFallback(String query, Throwable ex) {
        throw new RuntimeException("SQL water-list search query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode nearFallback(double lat, double lon, double radiusKm, Throwable ex) {
        throw new RuntimeException("SQL water-list near query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode lastEditedFallback(Throwable ex) {
        throw new RuntimeException("SQL last-edited water body query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode browseFallback(String country, String state, int locType, String letter, boolean monitor,
                                   boolean fish, int page, Throwable ex) {
        throw new RuntimeException("SQL river browse query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode browseLettersFallback(String country, String state, int locType, boolean monitor, boolean fish,
                                          Throwable ex) {
        throw new RuntimeException("SQL river browse letters query failed", ex);
    }

    @SuppressWarnings("unused")
    public JsonNode statesFallback(String country, Throwable ex) {
        throw new RuntimeException("SQL resource states query failed", ex);
    }
}

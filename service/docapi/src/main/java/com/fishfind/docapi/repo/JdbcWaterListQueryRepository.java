package com.fishfind.docapi.repo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;

import java.util.List;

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
}

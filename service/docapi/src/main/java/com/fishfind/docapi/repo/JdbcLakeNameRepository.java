package com.fishfind.docapi.repo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@link LakeNameRepository} over {@code dbo.fn_lake_names_json}: one call however many water bodies a map answer
 * holds. Guarded by the shared {@code sqlRetry}/{@code sqlBreaker}.
 */
public class JdbcLakeNameRepository implements LakeNameRepository {

    static final String NAMES_SQL = "SELECT dbo.fn_lake_names_json(?)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcLakeNameRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "byIdsFallback")
    public Map<String, LakeName> byIds(Collection<String> lakeIds) {
        Map<String, LakeName> found = new HashMap<>();
        if (lakeIds.isEmpty()) {
            return found;
        }
        String list = objectMapper.valueToTree(lakeIds).toString();
        List<String> rows = jdbc.query(NAMES_SQL, ps -> ps.setNString(1, list), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        if (json == null || json.isBlank()) {
            throw new IllegalStateException("fn_lake_names_json returned NULL");
        }
        try {
            for (JsonNode lake : objectMapper.readTree(json)) {
                String id = lake.path("lakeId").asText().toUpperCase(Locale.ROOT);
                JsonNode name = lake.get("lakeName");
                JsonNode type = lake.get("locType");
                found.put(id, new LakeName(id,
                        name == null || name.isNull() ? null : name.asText(),
                        type == null || type.isNull() ? null : type.asInt()));
            }
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Database returned malformed water-body names JSON", ex);
        }
        return found;
    }

    @SuppressWarnings("unused")
    public Map<String, LakeName> byIdsFallback(Collection<String> lakeIds, Throwable ex) {
        throw new RuntimeException("SQL water-body names query failed for " + lakeIds.size() + " ids", ex);
    }
}

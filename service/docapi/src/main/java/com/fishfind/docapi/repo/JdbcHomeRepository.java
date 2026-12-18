package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/** {@link HomeRepository} over the envfish-db objects the home page used to call itself. */
public class JdbcHomeRepository implements HomeRepository {

    static final String LAKE_SQL = "SELECT TOP 1 lake_name FROM dbo.SearchLakeList(?) ORDER BY irank ASC";
    static final String FISH_SQL = "SELECT fish_name, fish_latin, fish_description, fish_image_id, fish_image_gender,"
            + " fish_image_juvenile FROM dbo.fn_edit_fish_general(?)";
    static final String CATCH_SQL = "SELECT dbo.fn_default_latest_catch_json()";
    static final String CATCH_PHOTO_SQL = "SELECT dbo.fn_catch_memo_photo_handler(?, ?)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public JdbcHomeRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "lakeFallback")
    public Optional<String> lakeName(String lakeId) {
        List<String> names = jdbc.query(LAKE_SQL, (rs, n) -> rs.getString(1), lakeId);
        return names.isEmpty() ? Optional.empty() : Optional.ofNullable(names.get(0));
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "fishFallback")
    public Optional<ObjectNode> fish(String fishId) {
        List<ObjectNode> rows = jdbc.query(FISH_SQL, (rs, n) -> fishRow(fishId, rs), fishId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private ObjectNode fishRow(String fishId, ResultSet rs) throws SQLException {
        ObjectNode o = mapper.createObjectNode();
        o.put("fish_id", fishId);
        o.put("fish_name", rs.getString("fish_name"));
        o.put("fish_latin", rs.getString("fish_latin"));
        o.put("fish_description", rs.getString("fish_description"));
        int imageId = rs.getInt("fish_image_id");
        if (rs.wasNull()) {
            o.putNull("fish_image_id");
        } else {
            o.put("fish_image_id", imageId);
        }
        o.put("fish_image_gender", rs.getBoolean("fish_image_gender"));
        o.put("fish_image_juvenile", rs.getBoolean("fish_image_juvenile"));
        return o;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "catchFallback")
    public Optional<ObjectNode> latestCatch() {
        String json = jdbc.queryForObject(CATCH_SQL, String.class);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        JsonNode node;
        try {
            node = mapper.readTree(json);
        } catch (Exception ex) {
            throw new IllegalStateException("fn_default_latest_catch_json returned invalid JSON", ex);
        }
        if (!(node instanceof ObjectNode)) {
            return Optional.empty();
        }
        ObjectNode card = (ObjectNode) node;
        String memo = text(card, "catch_memo_id");
        String photo = text(card, "catch_memo_photo_id");
        if (memo != null && photo != null) {
            byte[] bytes = jdbc.queryForObject(CATCH_PHOTO_SQL, byte[].class, memo, photo);
            if (bytes != null && bytes.length > 0) {
                card.put("catch_memo_photo_pic", Base64.getEncoder().encodeToString(bytes));
            } else {
                card.putNull("catch_memo_photo_pic");
            }
        }
        return Optional.of(card);
    }

    private static String text(ObjectNode o, String field) {
        JsonNode v = o.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }

    @SuppressWarnings("unused")
    public Optional<String> lakeFallback(String lakeId, Throwable ex) {
        throw new RuntimeException("SQL home lake query failed", ex);
    }

    @SuppressWarnings("unused")
    public Optional<ObjectNode> fishFallback(String fishId, Throwable ex) {
        throw new RuntimeException("SQL home fish query failed", ex);
    }

    @SuppressWarnings("unused")
    public Optional<ObjectNode> catchFallback(Throwable ex) {
        throw new RuntimeException("SQL home latest-catch query failed", ex);
    }
}

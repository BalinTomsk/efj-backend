package com.fishfind.docapi.repo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.util.HashMap;
import java.util.Map;

/**
 * Water-body comments through {@code dbo.fn_lake_comment_list_json}, {@code dbo.sp_lake_comment_add} and
 * {@code dbo.sp_lake_comment_delete} (envfish-db), guarded by the shared {@code sqlBreaker}. Both procedures answer
 * with a result code instead of failing, so a caller mistake never counts against the breaker. Only the read retries:
 * a retried post could store the comment twice.
 */
public class JdbcRiverCommentRepository implements RiverCommentRepository {

    static final String LIST_SQL = "SELECT dbo.fn_lake_comment_list_json(?, ?, ?)";

    /**
     * Each comment's {@link AuthorKey} (1.74.0), which the function does not return: viewer, water body. Read after the
     * list, deleted comments included, so every comment in the list has its row.
     */
    static final String AUTHOR_KEYS_SQL = "SET NOCOUNT ON; DECLARE @viewer UNIQUEIDENTIFIER = ?; "
            + "SELECT LOWER(CONVERT(char(36), c.lake_comment_id)) AS id, " + AuthorKey.sql("c.lake_comment_userid") + " AS authorKey "
            + "FROM dbo.lake_comment c WHERE c.lake_comment_lakeid = ?;";

    static final String ADD_SQL = "SET NOCOUNT ON; DECLARE @id UNIQUEIDENTIFIER, @r INT; "
            + "EXEC dbo.sp_lake_comment_add @lake = ?, @userid = ?, @text = ?, @comment_id = @id OUTPUT, @result = @r OUTPUT; "
            + "SELECT @r AS r, CONVERT(varchar(36), @id) AS id;";

    static final String DELETE_SQL = "SET NOCOUNT ON; DECLARE @r INT; "
            + "EXEC dbo.sp_lake_comment_delete @lake = ?, @comment_id = ?, @userid = ?, @is_admin = ?, @result = @r OUTPUT; "
            + "SELECT @r AS r;";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcRiverCommentRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "listFallback")
    public JsonNode list(String lakeId, String viewerId, int limit) {
        String json = jdbc.queryForObject(LIST_SQL, String.class, lakeId, viewerId, limit);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode list = objectMapper.readTree(json);
            addAuthorKeys(list.path("comments"), lakeId, viewerId);
            return list;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Comment JSON returned by the database is not valid JSON", ex);
        }
    }

    private void addAuthorKeys(JsonNode comments, String lakeId, String viewerId) {
        if (comments.isEmpty()) {
            return;
        }
        Map<String, String> keys = new HashMap<>();
        jdbc.query(AUTHOR_KEYS_SQL, (RowCallbackHandler) rs -> keys.put(rs.getString("id"), rs.getString("authorKey")), viewerId, lakeId);
        for (JsonNode comment : comments) {
            ((ObjectNode) comment).put("authorKey", keys.get(comment.path("commentId").asText()));
        }
    }

    @Override
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "addFallback")
    public Added add(String lakeId, String userId, String text) {
        Added added = jdbc.queryForObject(ADD_SQL,
                (rs, i) -> new Added(rs.getInt("r"), rs.getString("id") == null ? null : rs.getString("id").toLowerCase()),
                lakeId, userId, text);
        return added == null ? new Added(INVALID_TEXT, null) : added;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "deleteFallback")
    public int delete(String lakeId, String commentId, String userId, boolean admin) {
        Integer r = jdbc.queryForObject(DELETE_SQL, Integer.class, lakeId, commentId, userId, admin);
        return r == null ? NOT_FOUND : r;
    }

    @SuppressWarnings("unused")
    public JsonNode listFallback(String lakeId, String viewerId, int limit, Throwable ex) {
        throw new RuntimeException("SQL comment list failed for " + lakeId, ex);
    }

    @SuppressWarnings("unused")
    public Added addFallback(String lakeId, String userId, String text, Throwable ex) {
        throw new RuntimeException("SQL comment add failed for " + lakeId, ex);
    }

    @SuppressWarnings("unused")
    public int deleteFallback(String lakeId, String commentId, String userId, boolean admin, Throwable ex) {
        throw new RuntimeException("SQL comment delete failed for " + commentId, ex);
    }
}

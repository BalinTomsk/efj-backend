package com.fishfind.docapi.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Whom to tell and what was sent: {@code dbo.push_delivery} (envfish-db) through its procedures.
 *
 * <p>Called without the shared {@code sqlBreaker} and {@code sqlRetry} on purpose: a failed sweep must not count against
 * the live endpoints. {@link PushNotifier} handles the errors. No exception message here names a token.
 */
public class PushDeliveryRepository {

    /** {@code sp_push_delivery_result} outcomes. */
    static final int SENT = 1;
    static final int CLOSED = 2;
    static final int FAILED = 0;
    static final int NOT_TRIED = -1;

    static final String ANY_SQL = "SELECT dbo.fn_push_device_any()";
    static final String CLAIM_SQL = "EXEC dbo.sp_push_delivery_claim @stories = ?, @max = ?";
    static final String RESULT_SQL = "EXEC dbo.sp_push_delivery_result @news = ?, @userid = ?, @outcome = ?";
    static final String REMOVE_SQL = "EXEC dbo.sp_push_device_remove @userid = ?, @token = ?";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public PushDeliveryRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    /** Whether any phone gets push alerts at all. */
    public boolean anyDevice() {
        return Boolean.TRUE.equals(jdbc.queryForObject(ANY_SQL, Boolean.class));
    }

    /** Claims at most {@code max} deliveries, the oldest story first; empty when nothing is left to send. */
    public List<PushDelivery> claim(List<PushStory> stories, int max) {
        String json;
        try {
            json = objectMapper.writeValueAsString(stories.stream().map(PushDeliveryRepository::forClaim).toList());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("recent stories could not be written as JSON", ex);
        }
        Map<String, PushDelivery> found = new LinkedHashMap<>();
        jdbc.query(CLAIM_SQL, rs -> {
            String newsId = rs.getString("newsId");
            String userId = rs.getString("userId");
            String about = rs.getString("about");
            found.computeIfAbsent(newsId + "|" + userId, k -> new PushDelivery(newsId, userId, about, new ArrayList<>()))
                    .tokens().add(rs.getString("token"));
        }, json, max);
        return List.copyOf(found.values());
    }

    private static Map<String, Object> forClaim(PushStory s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("newsId", s.newsId());
        m.put("created", s.created());
        m.put("lakeId", s.lakeId());
        m.put("fishIds", s.fishIds() == null ? List.of() : s.fishIds());
        return m;
    }

    /** Records what became of a claim: one of the outcomes above. */
    public void result(PushDelivery delivery, int outcome) {
        jdbc.update(RESULT_SQL, delivery.newsId(), delivery.userId(), outcome);
    }

    /** Forgets a phone that FCM no longer knows, unless its token has moved to another account. */
    public void removeDevice(String userId, String token) {
        jdbc.update(REMOVE_SQL, userId, token);
    }
}

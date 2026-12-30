package com.fishfind.docapi.repo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Types;
import java.util.List;

/**
 * JDBC river query repository backed by {@code dbo.fn_river_unfished_json} /
 * {@code dbo.fn_lake_view_json}. Guarded by Resilience4j retry + circuit breaker, like every
 * other repository bean here.
 */
public class JdbcRiverQueryRepository implements RiverQueryRepository {

    /** Next un-processed water body as a single JSON document. */
    static final String UNFISHED_SQL = "SELECT dbo.fn_river_unfished_json(?, ?, ?)";

    /**
     * Full description document for one water body (name/stats/source/mouth/fish/gallery). Same
     * function the admin "Save JSON" View-tab export uses ({@code Editor/HandlerImage.ashx?lakejson=&
     * tab=view}); already live in {@code envfish-db} — no new DB object for this endpoint.
     */
    static final String DESCRIPTION_SQL = "SELECT dbo.fn_lake_view_json(?)";

    /**
     * Assigned-species document for one water body. Same function the admin "Save JSON" Fishing-tab
     * export uses ({@code Editor/EditLakeFish.aspx} → {@code HandlerImage.ashx?lakejson=&tab=fishing});
     * already live in {@code envfish-db} — no new DB object for this endpoint.
     */
    static final String FISH_SQL = "SELECT dbo.fn_lake_fishing_json(?)";

    /**
     * Source-tab document (the {@code side = 16} Tributaries link). Same function the admin "Save
     * JSON" Source-tab export uses ({@code Editor/EditLakeLink.aspx?Type=16} →
     * {@code HandlerImage.ashx?lakejson=&tab=source}); already live in {@code envfish-db}.
     */
    static final String SOURCE_SQL = "SELECT dbo.fn_lake_source_json(?)";

    /** Mouth-tab document ({@code side = 32}), same shape as {@link #SOURCE_SQL}. */
    static final String MOUTH_SQL = "SELECT dbo.fn_lake_mouth_json(?)";

    /**
     * Water-body search and ranking by name part / either GUID / either CGNDB code / state id / station MLI /
     * country / state, filtered by type, sorted and paged, as one {@code {total, limit, offset, items}} document.
     * The function picks the most selective supplied key to drive the lookup.
     */
    static final String SEARCH_SQL = "SELECT dbo.fn_river_search_json(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcRiverQueryRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "unfishedFallback")
    public JsonNode unfished(String country, String state, int river) {
        List<String> rows = jdbc.query(
                UNFISHED_SQL,
                ps -> {
                    ps.setString(1, country);
                    ps.setString(2, state);
                    ps.setInt(3, river);
                },
                (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parse(json);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "descriptionFallback")
    public JsonNode description(String lakeId) {
        List<String> rows = jdbc.query(DESCRIPTION_SQL, ps -> ps.setString(1, lakeId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #unfished}. */
    @SuppressWarnings("unused")
    public JsonNode unfishedFallback(String country, String state, int river, Throwable ex) {
        throw new RuntimeException("SQL river-unfished query failed", ex);
    }

    /** Circuit-breaker fallback for {@link #description}. */
    @SuppressWarnings("unused")
    public JsonNode descriptionFallback(String lakeId, Throwable ex) {
        throw new RuntimeException("SQL river-description query failed for id " + lakeId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "fishFallback")
    public JsonNode fish(String lakeId) {
        List<String> rows = jdbc.query(FISH_SQL, ps -> ps.setString(1, lakeId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #fish}. */
    @SuppressWarnings("unused")
    public JsonNode fishFallback(String lakeId, Throwable ex) {
        throw new RuntimeException("SQL river-fish query failed for id " + lakeId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "sourceFallback")
    public JsonNode source(String lakeId) {
        List<String> rows = jdbc.query(SOURCE_SQL, ps -> ps.setString(1, lakeId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #source}. */
    @SuppressWarnings("unused")
    public JsonNode sourceFallback(String lakeId, Throwable ex) {
        throw new RuntimeException("SQL river-source query failed for id " + lakeId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "mouthFallback")
    public JsonNode mouth(String lakeId) {
        List<String> rows = jdbc.query(MOUTH_SQL, ps -> ps.setString(1, lakeId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #mouth}. */
    @SuppressWarnings("unused")
    public JsonNode mouthFallback(String lakeId, Throwable ex) {
        throw new RuntimeException("SQL river-mouth query failed for id " + lakeId, ex);
    }

    /** The water bodies flowing into one water body (1.22.0); new in {@code envfish-db}, not a reused export. */
    static final String TRIBUTARIES_SQL = "SELECT dbo.fn_lake_inflows_json(?, ?)";

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "tributariesFallback")
    public JsonNode tributaries(String lakeId, int limit) {
        List<String> rows = jdbc.query(
                TRIBUTARIES_SQL,
                ps -> {
                    ps.setString(1, lakeId);
                    ps.setInt(2, limit);
                },
                (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #tributaries}. */
    @SuppressWarnings("unused")
    public JsonNode tributariesFallback(String lakeId, int limit, Throwable ex) {
        throw new RuntimeException("SQL river-tributaries query failed for id " + lakeId, ex);
    }

    /**
     * Fishing spots and visible catch logs with a position, for the app's map (1.38.0): the same two sources as the
     * website's river map (wfRiverViewer.aspx GetFishPoints / GetCatchMemoPoints), on existing objects only. Parameters:
     * viewer, admin bit, lake. {@code authorKey} (1.74.0): {@link AuthorKey}. Run on a real SQL Server (local envionx)
     * before release.
     */
    static final String MAP_POINTS_SQL = """
            SET NOCOUNT ON;
            DECLARE @viewer UNIQUEIDENTIFIER = ?;
            SELECT
                l.Lake_id AS guid,
                l.lake_name AS lakeName,
                JSON_QUERY(COALESCE((SELECT s.spot_lat AS lat, s.spot_lon AS lon FROM dbo.Spot s
                    WHERE s.lake_Id = l.Lake_id AND s.spot_lat IS NOT NULL AND s.spot_lon IS NOT NULL
                    FOR JSON PATH), '[]')) AS spots,
                JSON_QUERY(COALESCE((SELECT c.catch_memo_id AS catchLogId, c.catch_memo_fish_id AS fishId,
                        c.catch_memo_species AS species, c.catch_memo_title AS title,
                        CONVERT(char(10), c.catch_memo_catch_date, 23) AS catchDate,
                        c.catch_memo_lat AS lat, c.catch_memo_lon AS lon,
                        CAST(CASE WHEN c.catch_memo_userid = @viewer THEN 1 ELSE 0 END AS bit) AS mine,
                        """ + AuthorKey.sql("c.catch_memo_userid") + """
                         AS authorKey
                    FROM dbo.fn_catch_memo_list(l.Lake_id, @viewer, ?) c
                    WHERE c.catch_memo_lat IS NOT NULL AND c.catch_memo_lon IS NOT NULL
                    ORDER BY c.catch_memo_catch_date DESC, c.catch_memo_created DESC
                    FOR JSON PATH), '[]')) AS catches
            FROM dbo.Lake l WHERE l.Lake_id = ?
            FOR JSON PATH, WITHOUT_ARRAY_WRAPPER""";

    /**
     * A water body's recent catch logs for the app (1.53.0), on the existing {@code dbo.fn_catch_memo_list} only:
     * what the website's Fishing page shows the viewer, newest catch first, at most {@code limit}. Deliberately
     * narrow: no position, notes, bait, weather or photo; the display name is dropped when it is an email address
     * (early Google sign-ins stored the email as {@code userName}). {@code authorKey} (1.74.0): {@link AuthorKey}.
     * Parameters: viewer, limit, admin bit, lake. Run on a real SQL Server (local envionx, Guelph Lake 62 ms) before release.
     */
    static final String CATCHES_SQL = """
            SET NOCOUNT ON;
            DECLARE @viewer UNIQUEIDENTIFIER = ?;
            SELECT
                l.Lake_id AS guid,
                l.lake_name AS lakeName,
                JSON_QUERY(COALESCE((SELECT TOP (?) c.catch_memo_id AS catchLogId, c.catch_memo_fish_id AS fishId,
                        c.catch_memo_species AS species,
                        CONVERT(char(10), c.catch_memo_catch_date, 23) AS catchDate,
                        c.catch_memo_weight AS weight, c.catch_memo_weight_unit AS weightUnit,
                        c.catch_memo_length AS [length], c.catch_memo_length_unit AS lengthUnit,
                        c.catch_memo_released AS released,
                        COALESCE(
                            CASE WHEN c.catch_memo_angler LIKE N'%@%' THEN NULL ELSE NULLIF(LTRIM(RTRIM(c.catch_memo_angler)), N'') END,
                            CASE WHEN c.catch_memo_user_name LIKE N'%@%' THEN NULL ELSE NULLIF(LTRIM(RTRIM(c.catch_memo_user_name)), N'') END) AS angler,
                        c.catch_memo_private AS [private],
                        CAST(CASE WHEN c.catch_memo_userid = @viewer THEN 1 ELSE 0 END AS bit) AS mine,
                        """ + AuthorKey.sql("c.catch_memo_userid") + """
                         AS authorKey
                    FROM dbo.fn_catch_memo_list(l.Lake_id, @viewer, ?) c
                    ORDER BY COALESCE(c.catch_memo_catch_date, c.catch_memo_created) DESC, c.catch_memo_id
                    FOR JSON PATH, INCLUDE_NULL_VALUES), '[]')) AS catches
            FROM dbo.Lake l WHERE l.Lake_id = ?
            FOR JSON PATH, WITHOUT_ARRAY_WRAPPER""";

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "catchesFallback")
    public JsonNode catches(String lakeId, String viewerId, boolean admin, int limit) {
        List<String> rows = jdbc.query(CATCHES_SQL, ps -> {
            ps.setString(1, viewerId);
            ps.setInt(2, limit);
            ps.setBoolean(3, admin);
            ps.setString(4, lakeId);
        }, (rs, i) -> rs.getString(1));
        String json = String.join("", rows);
        return json.isBlank() ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #catches}. */
    @SuppressWarnings("unused")
    public JsonNode catchesFallback(String lakeId, String viewerId, boolean admin, int limit, Throwable ex) {
        throw new RuntimeException("SQL river-catches query failed for id " + lakeId, ex);
    }

    /**
     * Not served here: the Weather tab comes from env_service ({@link EnvRiverQueryRepository}, 1.45.0). The SQL Server
     * read ({@code dbo.fn_lake_weather_json}) was removed in 1.45.1, since its tables are no longer written.
     */
    @Override
    public JsonNode weather(String lakeId) {
        throw new UnsupportedOperationException("The Weather tab is served by env_service (EnvRiverQueryRepository)");
    }

    /**
     * Not served here: waterfalls and dams come from the envmap service ({@link EnvMapRiverQueryRepository}, 1.47.0).
     */
    @Override
    public JsonNode barriers(String lakeId) {
        throw new UnsupportedOperationException("Waterfalls and dams come from envmap (EnvMapRiverQueryRepository)");
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "mapPointsFallback")
    public JsonNode mapPoints(String lakeId, String viewerId, boolean admin) {
        // FOR JSON splits a long document over several rows of one column: join them.
        List<String> rows = jdbc.query(MAP_POINTS_SQL, ps -> {
            ps.setString(1, viewerId);
            ps.setBoolean(2, admin);
            ps.setString(3, lakeId);
        }, (rs, i) -> rs.getString(1));
        String json = String.join("", rows);
        return json.isBlank() ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #mapPoints}. */
    @SuppressWarnings("unused")
    public JsonNode mapPointsFallback(String lakeId, String viewerId, boolean admin, Throwable ex) {
        throw new RuntimeException("SQL river-map-points query failed for id " + lakeId, ex);
    }

    /**
     * The website river page's whole read (1.64.0): {@code dbo.fn_lake_viewer_json(lake, istrial, viewer, admin)}, one
     * scalar. Parameters: lake, trial bit, viewer (or NULL), admin bit.
     */
    static final String VIEWER_SQL = "SET NOCOUNT ON; SELECT dbo.fn_lake_viewer_json(?, ?, ?, ?)";

    /** One lake photo's bytes (1.64.0): {@code dbo.fn_lake_image_pic(imageId)}. */
    static final String LAKE_PHOTO_SQL = "SET NOCOUNT ON; SELECT dbo.fn_lake_image_pic(?)";

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "viewerFallback")
    public JsonNode viewer(String lakeId, boolean trial, String viewerId, boolean admin) {
        List<String> rows = jdbc.query(VIEWER_SQL, ps -> {
            ps.setString(1, lakeId);
            ps.setBoolean(2, trial);
            ps.setString(3, viewerId);
            ps.setBoolean(4, admin);
        }, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return json == null || json.isBlank() ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #viewer}. */
    @SuppressWarnings("unused")
    public JsonNode viewerFallback(String lakeId, boolean trial, String viewerId, boolean admin, Throwable ex) {
        throw new RuntimeException("SQL river-viewer query failed for id " + lakeId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "lakePhotoFallback")
    public byte[] lakePhoto(int imageId) {
        List<byte[]> rows = jdbc.query(LAKE_PHOTO_SQL, ps -> ps.setInt(1, imageId), (rs, i) -> rs.getBytes(1));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Circuit-breaker fallback for {@link #lakePhoto}. */
    @SuppressWarnings("unused")
    public byte[] lakePhotoFallback(int imageId, Throwable ex) {
        throw new RuntimeException("SQL lake-photo query failed for image " + imageId, ex);
    }

    /**
     * The website Fishing page's whole read (1.66.0): {@code dbo.fn_lake_fishing_viewer_json(lake, viewer, admin)}, one
     * scalar. Parameters: lake, viewer (or NULL), admin bit.
     */
    static final String FISHING_SQL = "SET NOCOUNT ON; SELECT dbo.fn_lake_fishing_viewer_json(?, ?, ?)";

    /** One catch-log photo's bytes (1.66.0): {@code dbo.fn_catch_memo_photo_handler(memo, photo)}. */
    static final String CATCH_PHOTO_SQL = "SET NOCOUNT ON; SELECT dbo.fn_catch_memo_photo_handler(?, ?)";

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "fishingFallback")
    public JsonNode fishing(String lakeId, String viewerId, boolean admin) {
        List<String> rows = jdbc.query(FISHING_SQL, ps -> {
            ps.setString(1, lakeId);
            ps.setString(2, viewerId);
            ps.setBoolean(3, admin);
        }, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return json == null || json.isBlank() ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #fishing}. */
    @SuppressWarnings("unused")
    public JsonNode fishingFallback(String lakeId, String viewerId, boolean admin, Throwable ex) {
        throw new RuntimeException("SQL river-fishing query failed for id " + lakeId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "catchPhotoFallback")
    public byte[] catchPhoto(String memoId, String photoId) {
        List<byte[]> rows = jdbc.query(CATCH_PHOTO_SQL, ps -> {
            ps.setString(1, memoId);
            ps.setString(2, photoId);
        }, (rs, i) -> rs.getBytes(1));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Circuit-breaker fallback for {@link #catchPhoto}. */
    @SuppressWarnings("unused")
    public byte[] catchPhotoFallback(String memoId, String photoId, Throwable ex) {
        throw new RuntimeException("SQL catch-photo query failed for memo " + memoId, ex);
    }

    /**
     * The website Regulations page's whole read (1.67.0): {@code dbo.fn_lake_regulations_viewer_json(lake)}, one scalar.
     */
    static final String REGULATIONS_SQL = "SET NOCOUNT ON; SELECT dbo.fn_lake_regulations_viewer_json(?)";

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "regulationsFallback")
    public JsonNode regulations(String lakeId) {
        List<String> rows = jdbc.query(REGULATIONS_SQL, ps -> ps.setString(1, lakeId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return json == null || json.isBlank() ? null : parse(json);
    }

    /** Circuit-breaker fallback for {@link #regulations}. */
    @SuppressWarnings("unused")
    public JsonNode regulationsFallback(String lakeId, Throwable ex) {
        throw new RuntimeException("SQL river-regulations query failed for id " + lakeId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "searchFallback")
    public JsonNode search(RiverSearchCriteria c) {
        List<String> rows = jdbc.query(
                SEARCH_SQL,
                ps -> {
                    ps.setString(1, c.name());
                    ps.setString(2, c.guid());
                    ps.setString(3, c.cgndb());
                    ps.setString(4, c.stateId());
                    ps.setString(5, c.mli());
                    ps.setString(6, c.country());
                    ps.setString(7, c.state());
                    if (c.locType() == null) {
                        ps.setNull(8, Types.INTEGER);
                    } else {
                        ps.setInt(8, c.locType());
                    }
                    ps.setString(9, c.sort());
                    ps.setInt(10, c.offset());
                    ps.setInt(11, c.limit());
                },
                (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? emptySearch(objectMapper, c) : parse(json);
    }

    /** The {@link #search} document for no matches. */
    static JsonNode emptySearch(ObjectMapper objectMapper, RiverSearchCriteria c) {
        ObjectNode out = objectMapper.createObjectNode();
        out.put("total", 0);
        out.put("limit", c.limit());
        out.put("offset", c.offset());
        out.putArray("items");
        return out;
    }

    /** Circuit-breaker fallback for {@link #search}. */
    @SuppressWarnings("unused")
    public JsonNode searchFallback(RiverSearchCriteria criteria, Throwable ex) {
        throw new RuntimeException("SQL river-search query failed", ex);
    }

    private JsonNode parse(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("River JSON returned by the database is not valid JSON", ex);
        }
    }
}

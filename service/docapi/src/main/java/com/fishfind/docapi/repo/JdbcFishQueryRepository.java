package com.fishfind.docapi.repo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.web.FishController.FishSearchItem;
import com.fishfind.docapi.web.FishController.FishSearchPage;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;

import java.sql.Types;
import java.util.List;

/**
 * JDBC fish query repository backed by the SQL Server function {@code dbo.SearchFishList}.
 * All DB access for fish-catalogue search goes through here.
 * Guarded by Resilience4j retry + circuit breaker, like every other repository bean here.
 */
public class JdbcFishQueryRepository implements FishQueryRepository {

    /**
     * Relevance-ranked species search. {@code dbo.SearchFishList} is a table-valued function that
     * normalizes the term itself and matches it against {@code fish_name}, {@code fish_latin} and the
     * {@code alt_name} synonyms, returning a lower {@code irank} for better matches — so ordering by
     * {@code irank} gives best-match-first, exactly like the Editor {@code FishList.aspx} search box.
     */
    static final String SEARCH_SQL =
            "SELECT fish_name, fish_latin, fish_id, irank FROM dbo.SearchFishList(?) ORDER BY irank ASC";

    /**
     * Regional code -> Latin name for one province. The whole document is built by the function, so the
     * repository only moves the string. {@code @codes} is a JSON array (not a delimited string) because
     * 762 of the 1041 species names contain a comma, and because OPENJSON exposes the element index,
     * which is what preserves the caller's ordering. A NULL third argument means "the whole province".
     */
    static final String CODE_LATIN_SQL = "SELECT dbo.fn_fish_code_latin_json(?, ?, ?)";

    /**
     * Batch common-name -> Latin name. Same JSON-array argument for the same reasons; the function
     * returns one element per requested name, in order, echoing the request in {@code query}.
     */
    static final String NAME_LATIN_SQL = "SELECT dbo.fn_fish_latin_json(?)";

    /** Water bodies holding one species (docapi 1.20.2, MCP find_water_bodies_by_fish). */
    static final String WATER_BODIES_SQL = "SELECT dbo.fn_fish_water_bodies_json(?, ?, ?, ?, ?, ?)";

    /** The species' water bodies near a point (docapi 1.46.0, app P3-04); NULL only for a bad fish/point. */
    static final String WATERS_NEAR_SQL = "SELECT dbo.fn_fish_waters_near_json(?, ?, ?, ?, ?)";

    /** One species, everything but images (docapi 1.27.0, MCP get_fish); NULL for an unknown species. */
    static final String INFO_SQL = "SELECT dbo.fn_fish_info_json(?)";

    /**
     * The fish page's photo list (docapi 1.32.0): every {@code dbo.fish_image} row of the species with its
     * credits, the default picture first (the one {@code dbo.fn_edit_fish_general} names, as the website's
     * fish viewer shows it), then newest first. Bound as (fishId, fishId, fishId).
     */
    static final String PHOTOS_SQL =
            "SELECT g.fish_image_id, g.fish_image_gender, g.fish_image_juvenile,"
            + " CASE WHEN g.fish_image_id = d.fish_image_id THEN 1 ELSE 0 END AS is_default,"
            + " i.fish_image_author, i.fish_image_source, i.fish_image_link, i.fish_image_label"
            + " FROM dbo.fn_fish_image_gallery(?) g"
            + " OUTER APPLY (SELECT TOP 1 e.fish_image_id FROM dbo.fn_edit_fish_general(?) e) d"
            + " OUTER APPLY dbo.fn_fish_image_info(?, g.fish_image_id) i"
            + " ORDER BY is_default DESC, g.fish_image_id DESC";

    /**
     * One photo's bytes. The gallery join keeps an id that is not this species' from falling back to the newest
     * picture, which {@code dbo.fn_fish_image_handler} does on its own. Bound as (fishId, imageId, fishId, imageId).
     */
    static final String PHOTO_SQL =
            "SELECT dbo.fn_fish_image_handler(?, ?) FROM dbo.fn_fish_image_gallery(?) g WHERE g.fish_image_id = ?";

    /** The website's species grid, {@code Editor/FishList.aspx} (docapi 1.63.0); a NULL type is every species. */
    static final String SPECIES_LIST_SQL = "SELECT dbo.fn_fish_species_list_json(?)";

    /** That grid's search box (docapi 1.63.0), {@code dbo.SearchFishList} best match first. */
    static final String SPECIES_SEARCH_SQL = "SELECT dbo.fn_fish_species_search_json(?)";

    /** The website's species page, {@code Resources/wfFishViewer.aspx} (docapi 1.65.0); NULL for an unknown fish. */
    static final String VIEWER_SQL = "SET NOCOUNT ON; SELECT dbo.fn_fish_viewer_json(?)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcFishQueryRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "searchFallback")
    public FishSearchPage search(String query) {
        // SearchFishList takes the raw term (varchar(64)) and normalizes it internally, so the term is
        // bound as a plain parameter with no LIKE-escaping — the function builds its own match variants.
        List<FishSearchItem> items = jdbc.query(
                SEARCH_SQL,
                ps -> ps.setString(1, query),
                (rs, i) -> new FishSearchItem(
                        rs.getString("fish_id"),
                        rs.getString("fish_name"),
                        rs.getString("fish_latin"),
                        rs.getInt("irank")));
        return new FishSearchPage(items, items.size(), query);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "codesFallback")
    public JsonNode codesToLatin(String country, String province, List<String> codes) {
        // A null country means "any" and a null code list means "the whole province"; both are passed
        // through as SQL NULLs rather than being branched on here, so the function owns the semantics.
        String codesJson = (codes == null) ? null : toJsonArray(codes);
        return queryJsonArray(CODE_LATIN_SQL, ps -> {
            ps.setString(1, country);
            ps.setString(2, province);
            ps.setString(3, codesJson);
        });
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "namesFallback")
    public JsonNode namesToLatin(List<String> names) {
        String namesJson = toJsonArray(names);
        return queryJsonArray(NAME_LATIN_SQL, ps -> ps.setString(1, namesJson));
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "waterBodiesFallback")
    public JsonNode waterBodies(String fishId, String country, String state, Integer locType,
                                int minProbability, int limit) {
        List<String> rows = jdbc.query(WATER_BODIES_SQL, ps -> {
            ps.setString(1, fishId);
            ps.setString(2, country);
            ps.setString(3, state);
            if (locType == null) {
                ps.setNull(4, java.sql.Types.INTEGER);
            } else {
                ps.setInt(4, locType);
            }
            ps.setInt(5, minProbability);
            ps.setInt(6, limit);
        }, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        if (json == null || json.isBlank()) {
            ObjectNode empty = objectMapper.createObjectNode();
            empty.put("total", 0);
            empty.put("limit", limit);
            empty.putArray("items");
            return empty;
        }
        return parseItem(json);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "watersNearFallback")
    public JsonNode watersNear(String fishId, double lat, double lon, int radiusKm, int limit) {
        List<String> rows = jdbc.query(WATERS_NEAR_SQL, ps -> {
            ps.setString(1, fishId);
            ps.setDouble(2, lat);
            ps.setDouble(3, lon);
            ps.setInt(4, radiusKm);
            ps.setInt(5, limit);
        }, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        if (json == null || json.isBlank()) {
            ObjectNode empty = objectMapper.createObjectNode();
            empty.put("fishId", fishId);
            empty.put("lat", lat);
            empty.put("lon", lon);
            empty.put("radiusKm", radiusKm);
            empty.put("limit", limit);
            empty.put("total", 0);
            empty.putArray("items");
            return empty;
        }
        return parseItem(json);
    }

    /**
     * Circuit-breaker fallback for {@link #watersNear}.
     */
    @SuppressWarnings("unused")
    public JsonNode watersNearFallback(String fishId, double lat, double lon, int radiusKm, int limit, Throwable ex) {
        throw new RuntimeException("SQL fish waters-near query failed for fish " + fishId, ex);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "infoFallback")
    public JsonNode info(String fishId) {
        List<String> rows = jdbc.query(INFO_SQL, ps -> ps.setString(1, fishId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? null : parseItem(json);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "photosFallback")
    public JsonNode photos(String fishId) {
        ArrayNode out = objectMapper.createArrayNode();
        jdbc.query(PHOTOS_SQL, ps -> {
            ps.setString(1, fishId);
            ps.setString(2, fishId);
            ps.setString(3, fishId);
        }, rs -> {
            ObjectNode item = out.addObject();
            item.put("imageId", rs.getInt("fish_image_id"));
            item.put("isDefault", rs.getInt("is_default") == 1);
            item.put("male", rs.getBoolean("fish_image_gender"));
            item.put("juvenile", rs.getBoolean("fish_image_juvenile"));
            putTrimmed(item, "author", rs.getString("fish_image_author"));
            putTrimmed(item, "source", rs.getString("fish_image_source"));
            putTrimmed(item, "link", rs.getString("fish_image_link"));
            putTrimmed(item, "label", rs.getString("fish_image_label"));
        });
        return out;
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "photoFallback")
    public byte[] photo(String fishId, int imageId) {
        List<byte[]> rows = jdbc.query(PHOTO_SQL, ps -> {
            ps.setString(1, fishId);
            ps.setInt(2, imageId);
            ps.setString(3, fishId);
            ps.setInt(4, imageId);
        }, (rs, i) -> rs.getBytes(1));
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "speciesListFallback")
    public JsonNode speciesList(Integer fishType) {
        return queryItems(SPECIES_LIST_SQL, ps -> {
            if (fishType == null) {
                ps.setNull(1, Types.INTEGER);
            } else {
                ps.setInt(1, fishType);
            }
        });
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "speciesSearchFallback")
    public JsonNode speciesSearch(String term) {
        return queryItems(SPECIES_SEARCH_SQL, ps -> ps.setString(1, term == null ? "" : term));
    }

    @Override
    @Retry(name = "sqlRetry")
    @CircuitBreaker(name = "sqlBreaker", fallbackMethod = "viewerFallback")
    public JsonNode viewer(String fishId) {
        List<String> rows = jdbc.query(VIEWER_SQL, ps -> ps.setString(1, fishId), (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return json == null || json.isBlank() ? null : parseItem(json);
    }

    /** Circuit-breaker fallback for {@link #viewer}. */
    @SuppressWarnings("unused")
    public JsonNode viewerFallback(String fishId, Throwable ex) {
        throw new RuntimeException("SQL fish-viewer query failed for fish " + fishId, ex);
    }

    /** A {@code {"items":[...]}} scalar; NULL or blank (the functions never return it) is an empty list. */
    private JsonNode queryItems(String sql, PreparedStatementSetter binder) {
        List<String> rows = jdbc.query(sql, binder, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        if (json == null || json.isBlank()) {
            ObjectNode empty = objectMapper.createObjectNode();
            empty.putArray("items");
            return empty;
        }
        return parseItem(json);
    }

    /** A blank credit is left out (the columns are NOT NULL, so "none" is stored as ''). */
    private static void putTrimmed(ObjectNode item, String key, String value) {
        if (value == null || value.isBlank()) {
            item.putNull(key);
        } else {
            item.put(key, value.trim());
        }
    }

    /**
     * Runs a scalar-JSON query and parses the result. Both functions are written to return {@code '[]'}
     * rather than NULL, but a NULL/blank scalar is still mapped to an empty array so a caller can never
     * receive something unparseable.
     */
    private JsonNode queryJsonArray(String sql, PreparedStatementSetter binder) {
        List<String> rows = jdbc.query(sql, binder, (rs, i) -> rs.getString(1));
        String json = rows.isEmpty() ? null : rows.get(0);
        return (json == null || json.isBlank()) ? objectMapper.createArrayNode() : parseItem(json);
    }

    /**
     * Renders the caller's list as a JSON array argument. Jackson does the escaping, so a name carrying
     * a quote or a backslash cannot terminate its own string and change the shape of the argument.
     */
    private String toJsonArray(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not render the lookup list as JSON", ex);
        }
    }

    private JsonNode parseItem(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Malformed JSON returned by the fish lookup function", ex);
        }
    }

    /**
     * Circuit-breaker fallback for {@link #search}.
     */
    @SuppressWarnings("unused")
    public FishSearchPage searchFallback(String query, Throwable ex) {
        throw new RuntimeException("SQL fish-search query failed", ex);
    }

    /**
     * Circuit-breaker fallback for {@link #codesToLatin}.
     */
    @SuppressWarnings("unused")
    public JsonNode codesFallback(String country, String province, List<String> codes, Throwable ex) {
        throw new RuntimeException("SQL fish-code lookup failed", ex);
    }

    /**
     * Circuit-breaker fallback for {@link #waterBodies}.
     */
    @SuppressWarnings("unused")
    public JsonNode waterBodiesFallback(String fishId, String country, String state, Integer locType,
                                        int minProbability, int limit, Throwable ex) {
        throw new RuntimeException("SQL fish water-bodies query failed for fish " + fishId, ex);
    }

    /** Circuit-breaker fallback for {@link #speciesList}. */
    @SuppressWarnings("unused")
    public JsonNode speciesListFallback(Integer fishType, Throwable ex) {
        throw new RuntimeException("SQL species-list query failed for type " + fishType, ex);
    }

    /** Circuit-breaker fallback for {@link #speciesSearch}. */
    @SuppressWarnings("unused")
    public JsonNode speciesSearchFallback(String term, Throwable ex) {
        throw new RuntimeException("SQL species-search query failed", ex);
    }

    /**
     * Circuit-breaker fallback for {@link #info}.
     */
    @SuppressWarnings("unused")
    public JsonNode infoFallback(String fishId, Throwable ex) {
        throw new RuntimeException("SQL fish-info query failed for fish " + fishId, ex);
    }

    /**
     * Circuit-breaker fallback for {@link #photos}.
     */
    @SuppressWarnings("unused")
    public JsonNode photosFallback(String fishId, Throwable ex) {
        throw new RuntimeException("SQL fish-photos query failed for fish " + fishId, ex);
    }

    /**
     * Circuit-breaker fallback for {@link #photo}.
     */
    @SuppressWarnings("unused")
    public byte[] photoFallback(String fishId, int imageId, Throwable ex) {
        throw new RuntimeException("SQL fish-photo query failed for fish " + fishId + " image " + imageId, ex);
    }

    /**
     * Circuit-breaker fallback for {@link #namesToLatin}.
     */
    @SuppressWarnings("unused")
    public JsonNode namesFallback(List<String> names, Throwable ex) {
        throw new RuntimeException("SQL fish-name lookup failed", ex);
    }
}

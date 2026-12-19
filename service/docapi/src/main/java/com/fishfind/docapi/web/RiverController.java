package com.fishfind.docapi.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.domain.DocumentType;
import com.fishfind.docapi.repo.RiverDescriptionCommandRepository;
import com.fishfind.docapi.repo.RiverFishCommandRepository;
import com.fishfind.docapi.repo.RiverLinkCommandRepository;
import com.fishfind.docapi.repo.RiverQueryRepository;
import com.fishfind.docapi.repo.RiverSearchCriteria;
import com.fishfind.docapi.service.ApiProblemException;
import com.fishfind.docapi.service.DocumentNotFoundException;
import com.fishfind.docapi.service.ApiProblemException;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * River / water-body endpoints under {@code /api/v1/river}.
 *
 * <p>{@code GET /api/v1/river/unfished?country=&state=&river=} returns the next un-processed water
 * body of a given type in a state (no fish assigned, not flagged "No Fish") — a native docapi
 * duplicate of the frontend {@code Resources/wbUnFish.aspx} endpoint the add-fish tooling uses, backed
 * by {@code dbo.fn_river_unfished_json}. Parameter handling mirrors that page: a bad {@code country}/
 * {@code state} falls back to the default and a bad {@code river} to {@code 2} (no 400s), so the
 * endpoint always answers with a result for the effective parameters.
 *
 * <p>{@code GET /api/v1/river/description/{guid}} returns the full description document for one water
 * body — a native docapi duplicate of the admin "Save JSON" View-tab export
 * ({@code Editor/HandlerImage.ashx?lakejson=&tab=view}), backed by the already-live
 * {@code dbo.fn_lake_view_json}. The underlying content (name, description, stats, source/mouth) is
 * the same public data shown on {@code Resources/wfRiverViewer.aspx} to anonymous visitors — the
 * admin gate on the frontend export path is about that download convenience, not data sensitivity.
 *
 * <p>{@code GET /api/v1/river/fish/{guid}} returns the assigned-species document for one water body —
 * a native docapi duplicate of the admin "Save JSON" Fishing-tab export
 * ({@code Editor/EditLakeFish.aspx} → {@code HandlerImage.ashx?lakejson=&tab=fishing}), backed by the
 * already-live {@code dbo.fn_lake_fishing_json}. Same public-data reasoning as {@code description}: the
 * assigned species list is shown publicly on {@code Resources/wfRiverViewer.aspx}.
 *
 * <p>{@code PATCH /api/v1/river/fish/{guid}} is the write counterpart, duplicating the "Add" form on
 * that same {@code EditLakeFish.aspx} page ({@code AddFishToLake}): a JSON array body of
 * {@code {fishId, link, trustLevel, year, status}} entries, upserted in one batch via
 * {@code dbo.sp_lake_fish_upsert_batch}. Deliberately narrow — a species already assigned to the lake
 * <strong>with</strong> a source link is left untouched ({@code action: "skipped"}) rather than
 * overwritten, so callers should only send species that are new or still missing a link.
 *
 * <p>{@code PATCH /api/v1/river/description/{guid}} is a second, independent write — a JSON merge
 * patch of the {@code Editor/LakeEditor.aspx} "General" tab's editable fields, via
 * {@code dbo.sp_lake_description_update}. Only keys present in the body are touched. Deliberately
 * protects the identity/linkage fields that page shows read-only in this exact spot —
 * {@code lakeName}, {@code source}/{@code sourceId}, {@code mouth}/{@code mouthId} — reporting them
 * back as {@code protectedFields} rather than silently dropping or applying them.
 *
 * <p>{@code GET /api/v1/river/source/{guid}} and {@code GET /api/v1/river/mouth/{guid}} return the
 * Source/Mouth tab documents — native docapi duplicates of the admin "Save JSON" export on
 * {@code Editor/EditLakeLink.aspx?Type=16} / {@code ?Type=32} (the same "Save JSON" button, which
 * downloads {@code HandlerImage.ashx?lakejson=&tab=source|mouth}), backed by the already-live
 * {@code dbo.fn_lake_source_json} / {@code dbo.fn_lake_mouth_json}.
 *
 * <p>{@code PATCH /api/v1/river/source/{guid}} and {@code PATCH /api/v1/river/mouth/{guid}} are the
 * write counterparts — a JSON merge patch of that tab's editable fields (lat/lon/elevation/country/
 * state/county/city/district/municipality/region/zone/coast/location/description), via the new
 * {@code dbo.sp_lake_source_update} / {@code dbo.sp_lake_mouth_update}. Deliberately protects every
 * identity/linkage field {@code EditLakeLink.aspx} shows read-only in that exact spot — the main water
 * body's own {@code lakeName}/{@code guid}, and the linked point's {@code pointName}/{@code pointId} —
 * reporting them back as {@code protectedFields} rather than silently dropping or applying them, same
 * as {@code description}.
 *
 * <p>{@code PATCH /api/v1/river/source/{guid}/point} and {@code PATCH /api/v1/river/mouth/{guid}/point} (1.25.0)
 * are the relink those two refuse: body {@code {"pointId": "<guid>"}} makes that water body the source/mouth,
 * via {@code dbo.sp_lake_link_assign} (the {@code EditLakeLink.aspx} "Point" save, {@code sp_assign_border}
 * included).
 *
 * <p>{@code GET /api/v1/river/search?name=&guid=&cgndb=&stateId=&mli=&limit=} finds water bodies by part of a
 * name, either GUID ({@code lake_id} / {@code secondary_id}), either CGNDB code ({@code CGNDB} /
 * {@code CGNDM}), the province's/state's own id ({@code state_id}, 1.23.0) or the MLI of a linked water
 * station, via {@code dbo.fn_river_search_json}. Every supplied criterion must match; parameter names are
 * case-insensitive ({@code CGNDB=}, {@code MLI=}, {@code stateid=}). Since 1.26.0 it also ranks:
 * {@code &country=&state=} (the source or mouth is there; enough on their own), {@code &locType=} (bitmask filter),
 * {@code &sort=name|length_desc|length_asc|area_desc|depth_desc} and {@code &offset=}, and {@code total} counts
 * every match — {@code ?state=ME&locType=2&sort=length_desc&limit=1} is the longest river in Maine.
 *
 * <p>{@code GET /api/v1/river/tributaries/{guid}?limit=} (1.22.0) lists the water bodies that flow INTO one
 * water body — the reverse of {@code /source} and {@code /mouth} — via {@code dbo.fn_lake_inflows_json}.
 *
 * <p>{@code GET /api/v1/river/barriers/{guid}} (1.24.0) lists one water body's waterfalls and dams, from the envmap
 * service since 1.47.0 (503 when it is down). The description document's {@code waterfalls} / {@code dams} come from
 * there too and are left out when it is down.
 *
 * <p>{@code PATCH /api/v1/river/zone/{guid}} (1.50.0, admin only) assigns a fishing-regulation zone (e.g. an Ontario
 * FMZ number) to the source and/or mouth of one water body: body {@code {"zone": 12, "end": "source"|"mouth"|"both"}}
 * ({@code end} defaults to {@code both}; {@code zone:null} clears it). It writes {@code dbo.Tributaries.zone} through the
 * same {@code sp_lake_source_update} / {@code sp_lake_mouth_update} as the Source/Mouth PATCH, and answers each end's
 * zone before and after.
 */
@RestController
@RequestMapping(value = "/api/v1/river", produces = MediaType.APPLICATION_JSON_VALUE)
public class RiverController {

    static final String DEFAULT_COUNTRY = "CA";
    static final String DEFAULT_STATE = "ON";
    static final int DEFAULT_RIVER = 2;

    /** Refuses a batch this large rather than looping unboundedly (mirrors the {@code ?fishes=} cap). */
    static final int MAX_FISH_BATCH = 500;

    /** Valid locType values (water-body type bitmask; see the frontend RscRiverList / wbUnFish). */
    private static final Set<Integer> VALID_RIVER =
            Set.of(1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096, 8192);

    /** Refuses a patch this large; a single water body's editable fields never come close. */
    static final int MAX_PATCH_FIELDS = 100;

    static final int SEARCH_DEFAULT_LIMIT = 50;
    static final int SEARCH_MAX_LIMIT = 200;

    /** Deepest page a search may ask for (1.26.0); the largest country-wide ranking is ~33k water bodies. */
    static final int SEARCH_MAX_OFFSET = 100_000;

    /** Every {@code locType} bit set: the 14 water-body types of {@link #VALID_RIVER}. */
    static final int LOC_TYPE_ALL = 16383;

    /** A name part shorter than this would match a large share of ~196k water bodies. */
    static final int SEARCH_MIN_NAME = 2;

    /** {@code lake_name} is {@code nvarchar(64)}; so is {@code WaterStation.MLI}'s {@code varchar(64)}. */
    static final int SEARCH_MAX_TERM = 64;

    /**
     * CGNDB / CGNDM are {@code varchar(10)}: a water body's national non-GUID id -- the 5-letter CGNDB key in Canada,
     * the GNIS feature id (6-7 digits) in the USA.
     */
    static final Pattern CGNDB_PATTERN = Pattern.compile("[A-Z0-9]{1,10}");

    /**
     * {@code lake.state_id} is {@code varchar(32)}: a province's/state's own id (BC GNIS id {@code 39325},
     * Alberta FWMIS id {@code 4309}; other jurisdictions use letters and separators, e.g. {@code 27-0133-00}).
     */
    static final Pattern STATE_ID_PATTERN = Pattern.compile("[A-Za-z0-9._/-]{1,32}");

    /** A GUID in 32-hex form once braces, dashes and whitespace are stripped. */
    private static final Pattern HEX32_PATTERN = Pattern.compile("[0-9a-f]{32}");

    private final RiverQueryRepository queryRepository;
    private final RiverFishCommandRepository fishCommandRepository;
    private final RiverDescriptionCommandRepository descriptionCommandRepository;
    private final RiverLinkCommandRepository linkCommandRepository;
    private final ObjectMapper objectMapper;

    public RiverController(RiverQueryRepository queryRepository,
                            RiverFishCommandRepository fishCommandRepository,
                            RiverDescriptionCommandRepository descriptionCommandRepository,
                            RiverLinkCommandRepository linkCommandRepository,
                            ObjectMapper objectMapper) {
        this.queryRepository = queryRepository;
        this.fishCommandRepository = fishCommandRepository;
        this.descriptionCommandRepository = descriptionCommandRepository;
        this.linkCommandRepository = linkCommandRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * The next un-processed water body for the given country/state/river-type.
     *
     * @param country ISO-2 country (echoed only; the query filters by state) — default {@value #DEFAULT_COUNTRY}
     * @param state   ISO-2 state/province (the filter) — default {@value #DEFAULT_STATE}
     * @param river   locType value — default {@value #DEFAULT_RIVER} (river)
     * @return the water body as JSON in the response envelope ({@code found:false} when none remain)
     */
    @GetMapping("/unfished")
    public ApiResponse<JsonNode> unfished(
            @RequestParam(required = false) String country,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) Integer river) {
        String cleanCountry = cleanCode(country, DEFAULT_COUNTRY);
        String cleanState = cleanCode(state, DEFAULT_STATE);
        int cleanRiver = parseRiver(river);
        return ApiResponse.ok(queryRepository.unfished(cleanCountry, cleanState, cleanRiver));
    }

    /**
     * Finds and ranks water bodies by any combination of: part of a name, either GUID, either CGNDB code, the
     * province's/state's own id, the MLI of a linked water station, or the country/state of the source or
     * mouth (1.26.0) — filtered by type, sorted and paged. Every supplied criterion must match (AND).
     *
     * <p>Parameter names are matched case-insensitively, so {@code ?CGNDB=FEFUL} and {@code ?MLI=02HC024}
     * work as well as the lower-case forms.
     *
     * @param params {@code name} (≥ {@value #SEARCH_MIN_NAME} chars, substring of the primary/alt/French
     *               name), {@code guid} (36-char, 32-hex or braced; matches {@code lake_id} or
     *               {@code secondary_id}), {@code cgndb} (1–10 letters/digits; matches {@code CGNDB} or
     *               {@code CGNDM}), {@code stateId} (1–32 letters/digits/{@code . _ / -}; matches
     *               {@code state_id} exactly), {@code mli} (station id), {@code country} / {@code state}
     *               (two letters; the source OR mouth is there), {@code locType} (bitmask 1..{@value #LOC_TYPE_ALL};
     *               a filter only), {@code sort} (one of {@link RiverSearchCriteria#SORTS}, default
     *               {@code name}), {@code offset} (null/garbage/&lt;0 → 0; capped at {@value #SEARCH_MAX_OFFSET}),
     *               {@code limit} (null/&lt;1 → {@value #SEARCH_DEFAULT_LIMIT}; capped at {@value #SEARCH_MAX_LIMIT})
     * @return {@code {items, total, limit, offset, query}} — {@code total} counts every match; {@code items} is
     *         empty (never 404) when nothing matches
     * @throws InvalidDocumentException if no criterion is given or one is malformed (→ 400)
     */
    @GetMapping("/search")
    public ApiResponse<RiverSearchPage> search(@RequestParam Map<String, String> params) {
        String name = trimToNull(param(params, "name"));
        String guid = trimToNull(param(params, "guid"));
        String cgndb = trimToNull(param(params, "cgndb"));
        String stateId = trimToNull(param(params, "stateId"));
        String mli = trimToNull(param(params, "mli"));
        String country = trimToNull(param(params, "country"));
        String state = trimToNull(param(params, "state"));
        if (name == null && guid == null && cgndb == null && stateId == null && mli == null
                && country == null && state == null) {
            throw new InvalidDocumentException(
                    "At least one of name, guid, cgndb, stateId, mli, country, state is required");
        }
        if (name != null && (name.length() < SEARCH_MIN_NAME || name.length() > SEARCH_MAX_TERM)) {
            throw new InvalidDocumentException(
                    "name must be " + SEARCH_MIN_NAME + " to " + SEARCH_MAX_TERM + " characters");
        }
        if (guid != null) {
            guid = normalizeGuid(guid);
        }
        if (cgndb != null) {
            cgndb = cgndb.toUpperCase(Locale.ROOT);
            if (!CGNDB_PATTERN.matcher(cgndb).matches()) {
                throw new InvalidDocumentException("cgndb must be 1 to 10 letters or digits");
            }
        }
        if (stateId != null) {
            checkStateId(stateId);
        }
        if (mli != null && mli.length() > SEARCH_MAX_TERM) {
            throw new InvalidDocumentException("mli must not exceed " + SEARCH_MAX_TERM + " characters");
        }
        country = country == null ? null : RegulationController.requireCode(country, "country");
        state = state == null ? null : RegulationController.requireCode(state, "state");
        Integer locType = parseLocType(trimToNull(param(params, "locType")));
        String sort = requireSort(trimToNull(param(params, "sort")));
        int offset = parseOffset(param(params, "offset"));
        int limit = parseLimit(param(params, "limit"));

        JsonNode found = queryRepository.search(new RiverSearchCriteria(name, guid, cgndb, stateId, mli,
                country, state, locType, sort, offset, limit));
        JsonNode items = found.path("items");
        if (!items.isArray()) {
            items = JsonNodeFactory.instance.arrayNode();
        }
        return ApiResponse.ok(new RiverSearchPage(items, found.path("total").asInt(items.size()), limit, offset,
                new RiverSearchQuery(name, guid, cgndb, stateId, mli, country, state, locType, sort)));
    }

    /** The echoed, normalized criteria of a search ({@code null} for any not supplied). */
    public record RiverSearchQuery(String name, String guid, String cgndb, String stateId, String mli,
                                   String country, String state, Integer locType, String sort) {
    }

    /** {@code sort}, lower-cased: one of {@link RiverSearchCriteria#SORTS}, absent = {@code name}. */
    static String requireSort(String sort) {
        if (sort == null) return RiverSearchCriteria.SORT_NAME;
        String s = sort.trim().toLowerCase(Locale.ROOT);
        if (!RiverSearchCriteria.SORTS.contains(s)) {
            throw new InvalidDocumentException("sort must be one of " + String.join(", ", RiverSearchCriteria.SORTS));
        }
        return s;
    }

    /** {@code locType}: absent = any type; otherwise a bitmask 1..{@value #LOC_TYPE_ALL}, else 400. */
    static Integer parseLocType(String value) {
        if (value == null) return null;
        try {
            int n = Integer.parseInt(value);
            if (n >= 1 && n <= LOC_TYPE_ALL) return n;
        } catch (NumberFormatException ignored) {
            // falls through to the 400
        }
        throw new InvalidDocumentException("locType must be a water-body type bitmask from 1 to " + LOC_TYPE_ALL);
    }

    /** A missing, non-numeric or negative offset is 0; a deeper one is capped (same leniency as limit). */
    private static int parseOffset(String value) {
        if (value == null) return 0;
        try {
            int n = Integer.parseInt(value.trim());
            return n < 0 ? 0 : Math.min(n, SEARCH_MAX_OFFSET);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /** Rejects a {@code stateId} that cannot be a {@code lake.state_id}; shared with the MCP search tool. */
    static void checkStateId(String stateId) {
        if (!STATE_ID_PATTERN.matcher(stateId).matches()) {
            throw new InvalidDocumentException("stateId must be 1 to 32 letters, digits or . _ / -");
        }
    }

    /**
     * The result of a river search.
     *
     * @param items  one page of matches as returned by {@code dbo.fn_river_search_json}, in the requested order
     * @param total  how many water bodies match in all (1.26.0; before, how many items were returned)
     * @param limit  the effective limit
     * @param offset the effective offset (1.26.0)
     * @param query  the normalized criteria that were searched
     */
    public record RiverSearchPage(JsonNode items, int total, int limit, int offset, RiverSearchQuery query) {
    }

    /** Case-insensitive lookup of a query parameter. */
    private static String param(Map<String, String> params, String key) {
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String v = value.trim();
        return v.isEmpty() ? null : v;
    }

    /** Accepts 36-char, 32-hex and braced forms; returns the canonical lower-case 36-char GUID. */
    static String normalizeGuid(String value) {
        String hex = value.replaceAll("[{}\\s-]", "").toLowerCase(Locale.ROOT);
        if (!HEX32_PATTERN.matcher(hex).matches()) {
            throw new InvalidDocumentException("guid is not a valid GUID");
        }
        return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-"
                + hex.substring(16, 20) + "-" + hex.substring(20);
    }

    /** A missing, non-numeric or &lt;1 limit becomes the default; anything larger is capped. */
    private static int parseLimit(String value) {
        if (value == null) return SEARCH_DEFAULT_LIMIT;
        try {
            int n = Integer.parseInt(value.trim());
            return n < 1 ? SEARCH_DEFAULT_LIMIT : Math.min(n, SEARCH_MAX_LIMIT);
        } catch (NumberFormatException ex) {
            return SEARCH_DEFAULT_LIMIT;
        }
    }

    /**
     * The full description document for one water body: name/alt names, description text, physical
     * stats, source/mouth detail, assigned fish, and the photo gallery (base64).
     *
     * <p>The literal {@code /description/…} prefix is matched ahead of any future templated route on
     * this controller.
     *
     * @param guid the water body's GUID
     * @return the document nested as real JSON in the response envelope
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/description/{guid}")
    public ApiResponse<JsonNode> description(@PathVariable String guid) {
        JsonNode document = queryRepository.description(guid);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /**
     * The description document with the gallery's base64 photos left out when the caller asks
     * {@code ?photo=false}. Each {@code images[]} entry keeps its {@code id}, {@code source},
     * {@code author}, {@code link} and {@code date}; only {@code pic} goes. The photos are almost all
     * of the response (Guelph Lake: 2 photos, ~499 KB of a ~3 KB document), and a client that does
     * not show the gallery (the Android app) never reads them. Every other field is the same as the
     * plain {@code GET /description/{guid}}.
     *
     * <p>Mapped with {@code params = "photo"}, so it only takes requests that carry the parameter;
     * without it {@link #description} answers unchanged. The value is parsed here rather than bound
     * as a {@code boolean}, so a bad value is a 400 and never reaches the catch-all handler as a 500.
     * The document is copied before the photos are removed, so a cached copy is never changed.
     *
     * @param guid  the water body's GUID
     * @param photo {@code false}/{@code 0} to leave the photos out, {@code true}/{@code 1} to keep them
     * @return the document nested as real JSON in the response envelope
     * @throws InvalidDocumentException  for any other {@code photo} value (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping(value = "/description/{guid}", params = "photo")
    public ApiResponse<JsonNode> descriptionWithPhotoChoice(@PathVariable String guid, @RequestParam String photo) {
        boolean withPhoto = parsePhotoFlag(photo);
        ApiResponse<JsonNode> full = description(guid);
        if (withPhoto || !(full.data() instanceof ObjectNode object)) {
            return full;
        }
        ObjectNode slim = object.deepCopy();
        JsonNode images = slim.get("images");
        if (images != null && images.isArray()) {
            images.forEach(image -> {
                if (image instanceof ObjectNode entry) {
                    entry.remove("pic");
                }
            });
        }
        return ApiResponse.ok(slim);
    }

    /** {@code true}/{@code 1} or {@code false}/{@code 0}, any case; anything else is a 400. */
    static boolean parsePhotoFlag(String photo) {
        String value = photo == null ? "" : photo.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "true", "1" -> true;
            case "false", "0" -> false;
            default -> throw new InvalidDocumentException("photo must be true or false");
        };
    }

    /**
     * The assigned-species document for one water body: name/latin, conservation status, last-catch,
     * and the external link, per species.
     *
     * <p>The literal {@code /fish/…} prefix is matched ahead of any future templated route on this
     * controller, same as {@code /description/…}.
     *
     * @param guid the water body's GUID
     * @return the document nested as real JSON in the response envelope
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/fish/{guid}")
    public ApiResponse<JsonNode> fish(@PathVariable String guid) {
        JsonNode document = queryRepository.fish(guid);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /**
     * Upserts a batch of species assignments for one water body.
     *
     * @param guid the water body's GUID
     * @param body a JSON array: {@code [{"fishId","link","trustLevel","year","status"}, …]} — only
     *             {@code fishId} is required per entry; the rest are optional
     * @return one result per input item, in order, nested in the response envelope
     * @throws InvalidDocumentException if the body is missing, not a well-formed JSON array, empty, or
     *                                   over {@value #MAX_FISH_BATCH} entries (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @PatchMapping(value = "/fish/{guid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> patchFish(@PathVariable String guid, @RequestBody(required = false) String body) {
        JsonNode items = requireFishArray(body);
        JsonNode document = fishCommandRepository.upsertFish(guid, items.toString());
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /** Validates the PATCH body is a non-empty, size-capped JSON array. */
    private JsonNode requireFishArray(String body) {
        if (body == null || body.isBlank()) {
            throw new InvalidDocumentException("Request body must be a non-empty JSON array of fish entries");
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(body);
        } catch (JsonProcessingException ex) {
            throw new InvalidDocumentException("Request body is not well-formed JSON: " + ex.getOriginalMessage(), ex);
        }
        if (!node.isArray() || node.isEmpty()) {
            throw new InvalidDocumentException("Request body must be a non-empty JSON array of fish entries");
        }
        if (node.size() > MAX_FISH_BATCH) {
            throw new InvalidDocumentException("Request body must not exceed " + MAX_FISH_BATCH + " fish entries");
        }
        return node;
    }

    /**
     * Applies a JSON merge-patch to one water body's editable fields.
     *
     * @param guid the water body's GUID
     * @param body a JSON object of field-name → new value; a JSON {@code null} clears that field
     * @return {@code {lakeId, updated, ignored, protectedFields}} nested in the response envelope —
     *         see {@link RiverDescriptionCommandRepository#patchDescription} for the field names and
     *         what gets protected
     * @throws InvalidDocumentException  if the body is missing, not a well-formed JSON object, empty,
     *                                    or over {@value #MAX_PATCH_FIELDS} keys (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @PatchMapping(value = "/description/{guid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> patchDescription(@PathVariable String guid, @RequestBody(required = false) String body) {
        JsonNode patch = requireMergePatch(body);
        JsonNode document = descriptionCommandRepository.patchDescription(guid, patch.toString());
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /**
     * The Source-tab document for one water body: the linked point's name/id and its location fields.
     *
     * @param guid the water body's GUID
     * @return the document nested as real JSON in the response envelope
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/source/{guid}")
    public ApiResponse<JsonNode> source(@PathVariable String guid) {
        JsonNode document = queryRepository.source(guid);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /** Same as {@link #source(String)}, for the Mouth tab. */
    @GetMapping("/mouth/{guid}")
    public ApiResponse<JsonNode> mouth(@PathVariable String guid) {
        JsonNode document = queryRepository.mouth(guid);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /**
     * The water bodies that flow into one water body (1.22.0): those whose mouth is this one, plus the
     * inflows recorded on it (a lake), each once, by name.
     *
     * <p>Unlike the older {@code /{guid}} reads here, the GUID is validated before the repository is called:
     * a malformed one would otherwise be a SQL conversion error counted by the shared {@code sqlBreaker}.
     *
     * @param guid  the water body's GUID (36-char, 32-hex or braced)
     * @param limit null/&lt;1/non-numeric → {@value #SEARCH_DEFAULT_LIMIT}; capped at {@value #SEARCH_MAX_LIMIT}
     * @return {@code {guid, lakeName, total, limit, tributaries}} nested in the response envelope; an empty
     *         {@code tributaries} (never 404) when nothing flows in
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/tributaries/{guid}")
    public ApiResponse<JsonNode> tributaries(@PathVariable String guid,
                                             @RequestParam(required = false) String limit) {
        String id = normalizeGuid(guid);
        JsonNode document = queryRepository.tributaries(id, parseLimit(limit));
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ApiResponse.ok(document);
    }

    /**
     * The waterfalls and dams of one water body (1.24.0), named ones first. The GUID is validated before the
     * repository is called, as for {@code /tributaries}.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @return {@code {guid, lakeName, waterfalls, dams}} nested in the response envelope; empty arrays (never 404)
     *         when the water body has none
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/barriers/{guid}")
    public ApiResponse<JsonNode> barriers(@PathVariable String guid) {
        String id = normalizeGuid(guid);
        JsonNode document = queryRepository.barriers(id);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ApiResponse.ok(document);
    }

    /**
     * The website river map's personal layers for one water body (1.38.0, for the envfish-droid Map tab): its fishing
     * spots and the catch logs the caller may see that have a position, newest first. The caller is
     * {@value Caller#USER_HEADER} / {@value ViewerRole#HEADER} as cproxy stamps them; without a user no catch has a
     * position, so {@code catches} is empty. The GUID is validated before the repository is called.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @return {@code {guid, lakeName, spots:[{lat, lon}], catches:[{catchLogId, fishId, species, title, catchDate, lat,
     *         lon, mine}]}}; empty arrays (never 404) when it has none
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/mappoints/{guid}")
    public ApiResponse<JsonNode> mapPoints(
            @PathVariable String guid,
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        String id = normalizeGuid(guid);
        Caller caller = Caller.fromHeaders(role, user);
        JsonNode document = queryRepository.mapPoints(id, caller.userId(), caller.role() == ViewerRole.ADMIN);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ApiResponse.ok(document);
    }

    static final int CATCHES_DEFAULT_LIMIT = 20;
    static final int CATCHES_MAX_LIMIT = 50;

    /**
     * A water body's recent catch logs for the envfish-droid "Recent catches" list (1.53.0): what the website's
     * Fishing page shows the caller (public complete logs, the caller's own, all for an admin), newest catch first,
     * without position, notes, bait, weather or photos. Signed-in only: without {@value Caller#USER_HEADER} it is
     * {@code 401 sign_in_required} and nothing is queried. The GUID is validated before the repository is called.
     *
     * @param guid  the water body's GUID (36-char, 32-hex or braced)
     * @param limit 1..{@value #CATCHES_MAX_LIMIT}, default {@value #CATCHES_DEFAULT_LIMIT}; anything else is the default
     *              (over the cap is the cap)
     * @return {@code {guid, lakeName, limit, catches:[{catchLogId, fishId, species, catchDate, weight, weightUnit, length,
     *         lengthUnit, released, angler, private, mine}]}}; an empty {@code catches} (never 404) when it has none
     */
    @GetMapping("/catches/{guid}")
    public ApiResponse<JsonNode> catches(
            @PathVariable String guid,
            @RequestParam(required = false) String limit,
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        String id = normalizeGuid(guid);
        Caller caller = Caller.fromHeaders(role, user);
        if (caller.userId() == null) {
            throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "sign_in_required", "Sign in to see catch logs");
        }
        int n = catchesLimit(limit);
        JsonNode document = queryRepository.catches(id, caller.userId(), caller.role() == ViewerRole.ADMIN, n);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        if (document instanceof ObjectNode out) {
            out.put("limit", n);
        }
        return ApiResponse.ok(document);
    }

    static int catchesLimit(String raw) {
        if (raw == null) return CATCHES_DEFAULT_LIMIT;
        try {
            int n = Integer.parseInt(raw.trim());
            return n < 1 ? CATCHES_DEFAULT_LIMIT : Math.min(n, CATCHES_MAX_LIMIT);
        } catch (NumberFormatException ex) {
            return CATCHES_DEFAULT_LIMIT;
        }
    }

    /**
     * Everything one view of the website's {@code Resources/wfRiverViewer.aspx} reads (1.64.0), so that page runs no SQL
     * Server query: {@code dbo.fn_lake_viewer_json}, under the SQL column names the page used (see
     * {@link RiverQueryRepository#viewer}). The caller is {@value Caller#USER_HEADER} / {@value ViewerRole#HEADER} as
     * cproxy stamps them: a guest gets no catch positions and always the trial view, whatever {@code trial} says; an
     * admin gets the longer tributary / close-by lists. The GUID is validated before the repository is called.
     *
     * @param guid  the water body's GUID (36-char, 32-hex or braced)
     * @param trial {@code 0} for a registered visitor's full view; anything else (or missing) is the trial view
     * @return the document in the response envelope
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/viewer/{guid}")
    public ApiResponse<JsonNode> viewer(
            @PathVariable String guid,
            @RequestParam(required = false) String trial,
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        String id = normalizeGuid(guid);
        Caller caller = Caller.fromHeaders(role, user);
        boolean isTrial = caller.userId() == null || !"0".equals(trial == null ? null : trial.trim());
        JsonNode document = queryRepository.viewer(id, isTrial, caller.userId(), caller.role() == ViewerRole.ADMIN);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ApiResponse.ok(document);
    }

    /** How long a browser or proxy may keep a lake photo (1.64.0); a changed photo gets a new id. */
    static final int LAKE_PHOTO_CACHE_DAYS = 7;

    /**
     * One lake photo, the bytes behind a {@code /viewer/{guid}} {@code images[].lake_image_id} (1.64.0):
     * {@code dbo.fn_lake_image_pic}. Public, as the website's image handler always served lake photos; cached like
     * {@code /fish/photo}: public {@code max-age}, an ETag of {@code "lake-<id>-<length>"}, {@code If-None-Match}
     * answered with 304.
     *
     * @return 200 with the image, 304, or 404 when no photo has that id
     */
    @GetMapping(value = "/photo/{imageId}", produces = MediaType.ALL_VALUE)
    public ResponseEntity<byte[]> lakePhoto(@PathVariable int imageId,
                                            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        byte[] bytes = imageId < 1 ? null : queryRepository.lakePhoto(imageId);
        if (bytes == null || bytes.length == 0) {
            return ResponseEntity.notFound().build();
        }
        String etag = "\"lake-" + imageId + "-" + bytes.length + "\"";
        CacheControl cache = CacheControl.maxAge(Duration.ofDays(LAKE_PHOTO_CACHE_DAYS)).cachePublic();
        if (ifNoneMatch != null && ifNoneMatch.contains(etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(cache).build();
        }
        return ResponseEntity.ok()
                .eTag(etag)
                .cacheControl(cache)
                .contentType(MediaType.parseMediaType(NewsController.sniffContentType(bytes)))
                .contentLength(bytes.length)
                .body(bytes);
    }

    /**
     * Everything one view of the website's {@code Resources/wfRiverViewFishing.aspx} (the Fishing tab and its Catch Log)
     * reads (1.66.0), so that page runs no SQL Server query: {@code dbo.fn_lake_fishing_viewer_json}, under the SQL
     * column names the page used (see {@link RiverQueryRepository#fishing}). The caller is {@value Caller#USER_HEADER} /
     * {@value ViewerRole#HEADER} as cproxy stamps them: a guest gets no positions, no private memos and one photo per
     * memo; an admin gets every memo as editable. Never cached ({@code Cache-Control: no-store}): the document depends
     * on the caller and on likes and comments that change at any time. The GUID is validated before the repository is
     * called.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @return the document in the response envelope
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/fishing/{guid}")
    public ResponseEntity<ApiResponse<JsonNode>> fishing(
            @PathVariable String guid,
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        String id = normalizeGuid(guid);
        Caller caller = Caller.fromHeaders(role, user);
        JsonNode document = queryRepository.fishing(id, caller.userId(), caller.role() == ViewerRole.ADMIN);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(document));
    }

    /**
     * Everything one view of the website's {@code Resources/wfRiverViewRegulations.aspx} (the Regulations tab) reads
     * (1.67.0), so that page runs no SQL Server query: {@code dbo.fn_lake_regulations_viewer_json}, under the SQL column
     * names the page used (see {@link RiverQueryRepository#regulations}). The same for every caller. Never cached
     * ({@code Cache-Control: no-store}, and no copy here): Maximus asked for this page to read the database on every
     * view. The GUID is validated before the repository is called.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @return the document in the response envelope
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/regulations/{guid}")
    public ResponseEntity<ApiResponse<JsonNode>> regulations(@PathVariable String guid) {
        String id = normalizeGuid(guid);
        JsonNode document = queryRepository.regulations(id);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(document));
    }

    /** How long a browser or proxy may keep a catch-log photo (1.66.0); a replaced photo gets a new id. */
    static final int CATCH_PHOTO_CACHE_DAYS = 1;

    /**
     * One catch-log photo, the bytes behind a {@code /fishing/{guid}} {@code memos[].photos[].catch_memo_photo_id}
     * (1.66.0): {@code dbo.fn_catch_memo_photo_handler}. Public, as the website's image handler always served catch
     * photos (only positions are gated; the unguessable memo GUID is the gate); a hidden photo is a 404. Cached for a
     * day with an ETag of {@code "catch-<photo>-<length>"}, {@code If-None-Match} answered with 304: a photo hidden
     * later may stay in a browser cache for that day, as with the old handler's browser cache.
     *
     * @return 200 with the image, 304, or 404 when the memo has no visible photo with that id
     * @throws InvalidDocumentException if either id is not a GUID (→ 400)
     */
    @GetMapping(value = "/catch-photo/{memo}/{photo}", produces = MediaType.ALL_VALUE)
    public ResponseEntity<byte[]> catchPhoto(@PathVariable String memo, @PathVariable String photo,
                                             @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        String memoId = normalizeGuid(memo);
        String photoId = normalizeGuid(photo);
        byte[] bytes = queryRepository.catchPhoto(memoId, photoId);
        if (bytes == null || bytes.length == 0) {
            return ResponseEntity.notFound().build();
        }
        String etag = "\"catch-" + photoId + "-" + bytes.length + "\"";
        CacheControl cache = CacheControl.maxAge(Duration.ofDays(CATCH_PHOTO_CACHE_DAYS)).cachePublic();
        if (ifNoneMatch != null && ifNoneMatch.contains(etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(cache).build();
        }
        return ResponseEntity.ok()
                .eTag(etag)
                .cacheControl(cache)
                .contentType(MediaType.parseMediaType(NewsController.sniffContentType(bytes)))
                .contentLength(bytes.length)
                .body(bytes);
    }

    /**
     * The Weather tab of one water body (1.35.0, for the envfish-droid app): every monitoring station of it with its
     * latest water reading ({@code science}) and today's forecast ({@code weather}), each null when the station has
     * none -- {@code dbo.fn_lake_weather_json}, the document the website's {@code wfRiverViewWeather.aspx} renders.
     * The GUID is validated before the repository is called, as for {@code /barriers}.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @return {@code {guid, lakeName, stations:[{sid, mli, lat, lon, locName, science, weather}]}}; an empty
     *         {@code stations} (never 404) when the water body has no station
     * @throws InvalidDocumentException  if {@code guid} is not a GUID (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @GetMapping("/weather/{guid}")
    public ApiResponse<JsonNode> weather(@PathVariable String guid) {
        String id = normalizeGuid(guid);
        JsonNode document = queryRepository.weather(id);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        return ApiResponse.ok(document);
    }

    /**
     * Applies a JSON merge-patch to one water body's Source-tab fields.
     *
     * @param guid the water body's GUID
     * @param body a JSON object of field-name → new value; a JSON {@code null} clears that field
     * @return {@code {lakeId, updated, ignored, protectedFields}} nested in the response envelope —
     *         see {@link RiverLinkCommandRepository#patchSource} for the field names and what gets
     *         protected
     * @throws InvalidDocumentException  if the body is missing, not a well-formed JSON object, empty,
     *                                    or over {@value #MAX_PATCH_FIELDS} keys (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @PatchMapping(value = "/source/{guid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> patchSource(@PathVariable String guid, @RequestBody(required = false) String body) {
        JsonNode patch = requireMergePatch(body);
        JsonNode document = linkCommandRepository.patchSource(guid, patch.toString());
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /** Same as {@link #patchSource}, for the Mouth tab. */
    @PatchMapping(value = "/mouth/{guid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> patchMouth(@PathVariable String guid, @RequestBody(required = false) String body) {
        JsonNode patch = requireMergePatch(body);
        JsonNode document = linkCommandRepository.patchMouth(guid, patch.toString());
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, guid);
        }
        return ApiResponse.ok(document);
    }

    /**
     * Assigns another water body as this one's source (1.25.0): the "Point" relink of
     * {@code Editor/EditLakeLink.aspx?Type=16}, which {@link #patchSource} deliberately refuses. Both GUIDs are
     * validated before the repository is called, as for {@code /tributaries}.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @param body {@code {"pointId": "<guid>"}} — the water body that becomes the source
     * @return {@code {lakeId, side, pointId, pointName, previousPointId, previousPointName, changed, error}} nested
     *         in the response envelope; {@code changed:false} when that point was already the source
     * @throws InvalidDocumentException  if a GUID is malformed, {@code pointId} is missing, does not exist, or is
     *                                    the water body itself (→ 400)
     * @throws DocumentNotFoundException if no water body exists for {@code guid} (→ 404)
     */
    @PatchMapping(value = "/source/{guid}/point", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> assignSource(@PathVariable String guid, @RequestBody(required = false) String body) {
        return assignPoint(guid, RiverLinkCommandRepository.SOURCE, body);
    }

    /** Same as {@link #assignSource}, for the mouth ({@code EditLakeLink.aspx?Type=32}). */
    @PatchMapping(value = "/mouth/{guid}/point", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> assignMouth(@PathVariable String guid, @RequestBody(required = false) String body) {
        return assignPoint(guid, RiverLinkCommandRepository.MOUTH, body);
    }

    private ApiResponse<JsonNode> assignPoint(String guid, int side, String body) {
        String id = normalizeGuid(guid);
        JsonNode pointNode = requireMergePatch(body).get("pointId");
        if (pointNode == null || !pointNode.isTextual() || pointNode.asText().isBlank()) {
            throw new InvalidDocumentException("Request body must be {\"pointId\": \"<guid>\"}");
        }
        String pointId;
        try {
            pointId = normalizeGuid(pointNode.asText());
        } catch (InvalidDocumentException ex) {
            throw new InvalidDocumentException("pointId is not a valid GUID");
        }
        if (pointId.equals(id)) {
            throw new InvalidDocumentException("pointId must be a different water body");
        }
        JsonNode document = linkCommandRepository.assignPoint(id, side, pointId);
        if (document == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        String error = document.path("error").asText(null);
        if ("pointNotFound".equals(error)) {
            throw new InvalidDocumentException("pointId " + pointId + " is not a water body");
        }
        if (error != null) {
            throw new InvalidDocumentException("Point not assigned: " + error);
        }
        return ApiResponse.ok(document);
    }

    /** Highest zone number accepted (Ontario FMZ 1-20; BC stores region codes such as 102). */
    static final int MAX_ZONE = 9999;

    /**
     * Assigns a fishing-regulation zone to the source and/or mouth of one water body (1.50.0). Admin only: the
     * {@value ViewerRole#HEADER} header cproxy stamps must say admin. The GUID is validated before the repository is
     * called.
     *
     * @param guid the water body's GUID (36-char, 32-hex or braced)
     * @param body {@code {"zone": <1..9999 or null>, "end": "source" | "mouth" | "both"}}; {@code end} defaults to
     *             {@code both}, {@code zone: null} clears the zone
     * @return {@code {guid, lakeName, zone, ends:[{end, pointId, pointName, state, previousZone, zone}]}} — one entry
     *         per end written, its zone read back after the write
     * @throws ApiProblemException       403 when the caller is not an admin
     * @throws InvalidDocumentException  if the GUID, {@code zone} or {@code end} is invalid, or a key is unknown (→ 400)
     * @throws DocumentNotFoundException if no water body exists for the id (→ 404)
     */
    @PatchMapping(value = "/zone/{guid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> assignZone(@PathVariable String guid,
                                            @RequestHeader(value = ViewerRole.HEADER, required = false) String role,
                                            @RequestBody(required = false) String body) {
        if (ViewerRole.fromHeader(role) != ViewerRole.ADMIN) {
            throw new ApiProblemException(HttpStatus.FORBIDDEN, "forbidden", "Admin access is required");
        }
        String id = normalizeGuid(guid);
        JsonNode request = requireMergePatch(body);
        for (var it = request.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            if (!key.equals("zone") && !key.equals("end")) {
                throw new InvalidDocumentException("Unknown field '" + key + "'; the body is {\"zone\": n, \"end\": \"source|mouth|both\"}");
            }
        }
        if (!request.has("zone")) {
            throw new InvalidDocumentException("zone is required: a zone number 1.." + MAX_ZONE + ", or null to clear it");
        }
        JsonNode zoneNode = request.get("zone");
        Integer zone = null;
        if (!zoneNode.isNull()) {
            if (!zoneNode.isIntegralNumber() || !zoneNode.canConvertToInt()
                    || zoneNode.asInt() < 1 || zoneNode.asInt() > MAX_ZONE) {
                throw new InvalidDocumentException("zone must be an integer 1.." + MAX_ZONE + ", or null to clear it");
            }
            zone = zoneNode.asInt();
        }
        String end = "both";
        JsonNode endNode = request.get("end");
        if (endNode != null && !endNode.isNull()) {
            end = endNode.isTextual() ? endNode.asText().trim().toLowerCase(Locale.ROOT) : "";
            if (!end.equals("source") && !end.equals("mouth") && !end.equals("both")) {
                throw new InvalidDocumentException("end must be source, mouth or both");
            }
        }

        JsonNode sourceBefore = queryRepository.source(id);
        if (sourceBefore == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        ObjectNode patch = JsonNodeFactory.instance.objectNode();
        if (zone == null) patch.putNull("zone"); else patch.put("zone", zone);

        ObjectNode result = JsonNodeFactory.instance.objectNode();
        result.put("guid", id);
        result.set("lakeName", sourceBefore.path("lakeName"));
        if (zone == null) result.putNull("zone"); else result.put("zone", zone);
        var ends = result.putArray("ends");
        if (!end.equals("mouth")) {
            ends.add(writeZone(id, "source", sourceBefore, patch));
        }
        if (!end.equals("source")) {
            ends.add(writeZone(id, "mouth", queryRepository.mouth(id), patch));
        }
        return ApiResponse.ok(result);
    }

    /** Writes the zone of one end and reads it back: {@code {end, pointId, pointName, state, previousZone, zone}}. */
    private ObjectNode writeZone(String id, String end, JsonNode before, ObjectNode patch) {
        boolean source = end.equals("source");
        JsonNode written = source ? linkCommandRepository.patchSource(id, patch.toString())
                                  : linkCommandRepository.patchMouth(id, patch.toString());
        if (written == null) {
            throw new DocumentNotFoundException(DocumentType.WATERBODY, id);
        }
        JsonNode after = source ? queryRepository.source(id) : queryRepository.mouth(id);
        String key = source ? "sources" : "mouths";
        JsonNode row = before == null ? null : before.path(key).path(0);
        JsonNode rowAfter = after == null ? null : after.path(key).path(0);
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        JsonNode point = rowAfter != null && !rowAfter.isMissingNode() ? rowAfter : row;
        out.put("end", end);
        out.set("pointId", field(point, "pointId"));
        out.set("pointName", field(point, "pointName"));
        out.set("state", field(point, "state"));
        out.set("previousZone", field(row, "zone"));
        out.set("zone", field(rowAfter, "zone"));
        return out;
    }

    private static JsonNode field(JsonNode row, String name) {
        if (row == null || row.isMissingNode()) return JsonNodeFactory.instance.nullNode();
        JsonNode v = row.get(name);
        return v == null ? JsonNodeFactory.instance.nullNode() : v;
    }

    /**
     * Validates a merge-patch PATCH body is a non-empty, size-capped JSON object. Shared by
     * {@code description}/{@code source}/{@code mouth} — all three are the same JSON-merge-patch
     * mechanism against a different table/row.
     */
    private JsonNode requireMergePatch(String body) {
        if (body == null || body.isBlank()) {
            throw new InvalidDocumentException("Request body must be a non-empty JSON object of fields to patch");
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(body);
        } catch (JsonProcessingException ex) {
            throw new InvalidDocumentException("Request body is not well-formed JSON: " + ex.getOriginalMessage(), ex);
        }
        if (!node.isObject() || node.isEmpty()) {
            throw new InvalidDocumentException("Request body must be a non-empty JSON object of fields to patch");
        }
        if (node.size() > MAX_PATCH_FIELDS) {
            throw new InvalidDocumentException("Request body must not exceed " + MAX_PATCH_FIELDS + " fields");
        }
        return node;
    }

    /** Exactly-two A–Z letters, upper-cased; anything else falls back (mirrors wbUnFish CleanCode). */
    private static String cleanCode(String value, String fallback) {
        if (value == null) return fallback;
        String v = value.trim().toUpperCase(Locale.ROOT);
        if (v.length() != 2) return fallback;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c < 'A' || c > 'Z') return fallback;
        }
        return v;
    }

    /** A valid locType value, else {@value #DEFAULT_RIVER} (mirrors wbUnFish ParseRiver). */
    private static int parseRiver(Integer value) {
        if (value == null || !VALID_RIVER.contains(value)) return DEFAULT_RIVER;
        return value;
    }
}

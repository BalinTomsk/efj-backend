package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.repo.WaterListQueryRepository;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The water list of the website's {@code Editor/WindshieldListCA.aspx} (1.58.0), so that page reads nothing from SQL
 * Server: it calls these through cproxy, and {@code CachingWaterListQueryRepository} answers from memory (no expiry since
 * 1.58.1: the list is stable; the last-edited link 1 minute), reading SQL Server only for a key never seen.
 * <ul>
 *   <li>{@code GET /api/v1/river/list?country=&state=&locType=&letter=&page=} — one 25-row grid page:
 *       {@code {"items":[...]}}</li>
 *   <li>{@code GET /api/v1/river/list/letters?country=&state=&locType=} — the A-Z bar: {@code {"letters":[...]}}</li>
 *   <li>{@code GET /api/v1/river/list/search?q=} — the search box: {@code {"items":[...]}}</li>
 *   <li>{@code GET /api/v1/river/list/near?lat=&lon=&radius=} — the "near" box, nearest first:
 *       {@code {"items":[...]}} with {@code dist_km}</li>
 *   <li>{@code GET /api/v1/river/list/latest} — the admin "last lake" link: {@code {"lakeId":"..."|null}}</li>
 *   <li>1.60.0, {@code Resources/RscRiverList.aspx}: {@code GET /api/v1/river/list/browse?country=&state=&locType=&letter=&monitor=&fish=&page=},
 *       {@code /river/list/browse/letters?country=&state=&locType=&monitor=&fish=} and {@code /river/list/states?country=}</li>
 * </ul>
 * Every argument is validated before the repository is called (a 400, never a SQL error on the shared
 * {@code sqlBreaker}). An empty list is an answer, never a 404.
 */
@RestController
@RequestMapping(value = "/api/v1/river/list", produces = MediaType.APPLICATION_JSON_VALUE)
public class WaterListController {

    static final String DEFAULT_COUNTRY = "CA";
    static final String DEFAULT_STATE = "ON";
    static final int DEFAULT_LOC_TYPE = 1;
    /** The {@code locType} bitmask's widest value (see envfish-db docs/water-bodies.md). */
    static final int MAX_LOC_TYPE = 0xFFFF;
    static final int MAX_PAGE = 1000;
    static final int MAX_BROWSE_PAGE = 100000;
    static final int MAX_QUERY = 128;
    static final double DEFAULT_RADIUS_KM = 20;
    static final double MAX_RADIUS_KM = 500;

    private static final Pattern CODE = Pattern.compile("[A-Z]{2}");
    private static final Pattern LETTER = Pattern.compile("[A-Z0-9#$]");

    private final WaterListQueryRepository repository;

    public WaterListController(WaterListQueryRepository repository) {
        this.repository = repository;
    }

    /**
     * @param country two letters, default {@value #DEFAULT_COUNTRY}
     * @param state   two letters, default {@value #DEFAULT_STATE}
     * @param locType water-body type 1..{@value #MAX_LOC_TYPE}, default {@value #DEFAULT_LOC_TYPE}
     * @param letter  the A-Z bar value; only its first character counts (as in the SQL function's {@code nchar(1)}),
     *                so the page's "All" means "A". A letter, digit, {@code #} or {@code $} (every letter); missing or
     *                blank = only the digit rows
     * @param page    0-based 25-row page, 0..{@value #MAX_PAGE}, default 0
     */
    @GetMapping("")
    public ApiResponse<JsonNode> page(@RequestParam(required = false) String country,
                                      @RequestParam(required = false) String state,
                                      @RequestParam(required = false) String locType,
                                      @RequestParam(required = false) String letter,
                                      @RequestParam(required = false) String page) {
        return ApiResponse.ok(repository.page(code("country", country, DEFAULT_COUNTRY), code("state", state, DEFAULT_STATE),
                locType(locType), letter(letter), intIn("page", page, 0, 0, MAX_PAGE)));
    }

    @GetMapping("/letters")
    public ApiResponse<JsonNode> letters(@RequestParam(required = false) String country,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String locType) {
        return ApiResponse.ok(repository.letters(code("country", country, DEFAULT_COUNTRY),
                code("state", state, DEFAULT_STATE), locType(locType)));
    }

    /** @param q a name, alternative or French name, GUID, or CGNDB/CGNDM/state id; 1..{@value #MAX_QUERY} characters */
    @GetMapping("/search")
    public ApiResponse<JsonNode> search(@RequestParam(required = false) String q) {
        String term = q == null ? "" : q.trim();
        if (term.isEmpty()) {
            throw new InvalidDocumentException("q is required");
        }
        if (term.length() > MAX_QUERY) {
            throw new InvalidDocumentException("q may be at most " + MAX_QUERY + " characters");
        }
        return ApiResponse.ok(repository.search(term));
    }

    /**
     * @param lat    -90..90 (required), rounded to 1e-5° (about a metre)
     * @param lon    -180..180 (required), rounded to 1e-5°
     * @param radius km, more than 0 and at most {@value #MAX_RADIUS_KM}, default {@value #DEFAULT_RADIUS_KM}
     */
    @GetMapping("/near")
    public ApiResponse<JsonNode> near(@RequestParam(required = false) String lat,
                                      @RequestParam(required = false) String lon,
                                      @RequestParam(required = false) String radius) {
        double la = MapController.round5(number("lat", lat, null, -90, 90));
        double lo = MapController.round5(number("lon", lon, null, -180, 180));
        double r = number("radius", radius, DEFAULT_RADIUS_KM, 0, MAX_RADIUS_KM);
        if (r <= 0) {
            throw new InvalidDocumentException("radius must be more than 0 km");
        }
        return ApiResponse.ok(repository.near(la, lo, r));
    }

    @GetMapping("/latest")
    public ApiResponse<JsonNode> latest() {
        JsonNode doc = repository.lastEdited();
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        JsonNode id = doc == null ? null : doc.get("lake_id");
        if (id == null || id.isNull()) {
            out.putNull("lakeId");
        } else {
            out.put("lakeId", id.asText().toLowerCase(Locale.ROOT));
        }
        return ApiResponse.ok(out);
    }

    /**
     * 1.60.0, the grid of {@code Resources/RscRiverList.aspx}: one 25-row page of {@code dbo.fn_river_list} with the
     * page's monitor and fish filters. Same {@code country}/{@code state}/{@code locType}/{@code letter} rules as
     * {@link #page}; {@code monitor} and {@code fish} 0 or 1 (default 0); {@code page} 0..{@value #MAX_BROWSE_PAGE}
     * (the page's pager goes past 1000 for the largest lists).
     */
    @GetMapping("/browse")
    public ApiResponse<JsonNode> browse(@RequestParam(required = false) String country,
                                        @RequestParam(required = false) String state,
                                        @RequestParam(required = false) String locType,
                                        @RequestParam(required = false) String letter,
                                        @RequestParam(required = false) String monitor,
                                        @RequestParam(required = false) String fish,
                                        @RequestParam(required = false) String page) {
        return ApiResponse.ok(repository.browse(code("country", country, DEFAULT_COUNTRY),
                code("state", state, DEFAULT_STATE), locType(locType), letter(letter), flag("monitor", monitor),
                flag("fish", fish), intIn("page", page, 0, 0, MAX_BROWSE_PAGE)));
    }

    /** 1.60.0, the A-Z bar of {@code Resources/RscRiverList.aspx}: {@code {"letters":[...]}}. */
    @GetMapping("/browse/letters")
    public ApiResponse<JsonNode> browseLetters(@RequestParam(required = false) String country,
                                               @RequestParam(required = false) String state,
                                               @RequestParam(required = false) String locType,
                                               @RequestParam(required = false) String monitor,
                                               @RequestParam(required = false) String fish) {
        return ApiResponse.ok(repository.browseLetters(code("country", country, DEFAULT_COUNTRY),
                code("state", state, DEFAULT_STATE), locType(locType), flag("monitor", monitor), flag("fish", fish)));
    }

    /** 1.60.0, the state drop-down of {@code Resources/RscRiverList.aspx}: {@code {"states":[...]}}. */
    @GetMapping("/states")
    public ApiResponse<JsonNode> states(@RequestParam(required = false) String country) {
        return ApiResponse.ok(repository.states(code("country", country, DEFAULT_COUNTRY)));
    }

    static boolean flag(String name, String value) {
        return intIn(name, value, 0, 0, 1) == 1;
    }

    static String code(String name, String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String up = value.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(up).matches()) {
            throw new InvalidDocumentException(name + " must be two letters");
        }
        return up;
    }

    static int locType(String value) {
        return intIn("locType", value, DEFAULT_LOC_TYPE, 1, MAX_LOC_TYPE);
    }

    static String letter(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String first = value.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        if (!LETTER.matcher(first).matches()) {
            throw new InvalidDocumentException("letter must be a letter, a digit, # or $");
        }
        return first;
    }

    static int intIn(String name, String value, int fallback, int min, int max) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            int n = Integer.parseInt(value.trim());
            if (n >= min && n <= max) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // falls through to the 400
        }
        throw new InvalidDocumentException(name + " must be an integer " + min + ".." + max);
    }

    static double number(String name, String value, Double fallback, double min, double max) {
        if (value == null || value.isBlank()) {
            if (fallback == null) {
                throw new InvalidDocumentException(name + " is required");
            }
            return fallback;
        }
        try {
            double d = Double.parseDouble(value.trim());
            if (Double.isFinite(d) && d >= min && d <= max) {
                return d;
            }
        } catch (NumberFormatException ignored) {
            // falls through to the 400
        }
        throw new InvalidDocumentException(name + " must be a number " + (int) min + ".." + (int) max);
    }
}

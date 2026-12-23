package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fishfind.docapi.repo.EnvMapClient;
import com.fishfind.docapi.repo.EnvMapRepository;
import com.fishfind.docapi.service.ApiProblemException;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Map layers and lake attachments from the envmap service (1.46.0), the public face of envmap's internal
 * {@code /api/v1/envmap/*} (frontend → cproxy → docapi → envmap).
 * <ul>
 *   <li>River viewer ({@code Resources/wfRiverViewer.aspx}): {@code GET /lake/{guid}/shapes[?detail=]} (contours:
 *       outline, river centre line), {@code GET /lake/{guid}/depth[?detail=&limit=]} (depth contours, 1.68.0),
 *       {@code GET /shapes?bbox=&zoom=[&limit=]}, {@code GET /lake/{guid}/barriers} (dams,
 *       waterfalls), {@code GET /barriers?bbox=[&limit=]}. {@code Cache-Control: private, max-age=3600}.</li>
 *   <li>Lake "Maps" editor ({@code Editor/LakeMap.aspx}): {@code GET /lake/{guid}/maps}, {@code GET …/maps/{id}},
 *       {@code GET …/maps/{id}/file}, {@code POST /lake/{guid}/maps} (create), {@code PATCH …/maps/{id}} (update),
 *       {@code POST …/maps/{id}/delete}. cproxy passes GET, POST and PATCH only, so there is no PUT or DELETE here
 *       ({@code SpotController} deletes the same way). Not cached: the editor must see its own writes.</li>
 *   <li>Water-body documents (1.49.0; PDF, Word, OpenDocument, RTF, UTF-8 text): {@code GET /lake/{guid}/documents},
 *       {@code GET …/documents/{id}}, {@code GET …/documents/{id}/file}, {@code POST /lake/{guid}/documents} (add),
 *       {@code POST …/documents/{id}/delete}. The format rules (extensions, content must match) are envmap's.</li>
 *   <li>Regulation-zone shapes (1.54.0; <strong>admin only</strong>, reads included, 403 otherwise): the boundary
 *       polygon of a fishing-regulation zone per country, state and zone number ({@code dbo.Tributaries.zone}).
 *       {@code GET /zones[?country=&state=]} (no shapes), {@code GET /zones/at?lon=&lat=[&country=&state=]} (every
 *       zone at a point: zones may overlap, e.g. an Ontario FMZ and a New York region on Lake Ontario),
 *       {@code GET /zones/{id}} (GeoJSON Feature),
 *       {@code POST /zones} (add; 409 when that zone is stored), {@code PATCH /zones/{id}} (given fields only),
 *       {@code POST /zones/{id}/delete}. The shape rules (GeoJSON polygons, valid rings) are envmap's.</li>
 *   <li>Map-zone shapes (1.55.0; <strong>admin only</strong>, reads included, 403 otherwise): the boundary polygon of
 *       an administrative area that fishing regulations name, at level country, state, region, county or
 *       municipality.
 *       {@code GET /map-zones[?country=&state=&level=&county=&q=&limit=]} (no shapes),
 *       {@code GET /map-zones/at?lon=&lat=[&country=&level=]} (every area at a point), {@code GET /map-zones/{id}},
 *       {@code POST /map-zones}, {@code PATCH /map-zones/{id}}, {@code POST /map-zones/{id}/delete}. The level / name
 *       and shape rules are envmap's.</li>
 * </ul>
 * Ids and boxes are checked here (a 400 never reaches envmap). The file rules (allowed extensions, kind, size) are
 * envmap's; its 400 message is passed on. No role check on writes, the same rule as {@link NewsAdminController}: the
 * editor page is admin-gated by the frontend. The 7 MiB body cap of cproxy limits a file to about 5 MB (base64).
 * <p>The app's map tiles ({@link MapController}, {@code /api/v1/map/shapes}) are these shapes plus the water-body name
 * and type from SQL Server, which envmap does not have.
 */
@RestController
@RequestMapping(value = "/api/v1/envmap", produces = MediaType.APPLICATION_JSON_VALUE)
public class EnvMapController {

    static final int MAX_DETAIL = 100_000;
    static final int MAX_LIMIT = 2000;

    private static final CacheControl LAYER_CACHE = CacheControl.maxAge(3600, TimeUnit.SECONDS).cachePrivate();

    private final EnvMapRepository repository;

    public EnvMapController(EnvMapRepository repository) {
        this.repository = repository;
    }

    // ---- river viewer layers ----------------------------------------------------------------------------------

    @GetMapping("/lake/{guid}/shapes")
    public ResponseEntity<ApiResponse<JsonNode>> lakeShapes(@PathVariable String guid,
                                                            @RequestParam(required = false) String detail) {
        String lake = RiverController.normalizeGuid(guid);
        Integer d = optionalInt(detail, "detail", 1, MAX_DETAIL);
        return cached(repository.lakeShapes(lake, d));
    }

    @GetMapping("/lake/{guid}/depth")
    public ResponseEntity<ApiResponse<JsonNode>> lakeDepth(@PathVariable String guid,
                                                           @RequestParam(required = false) String detail,
                                                           @RequestParam(required = false) String limit) {
        String lake = RiverController.normalizeGuid(guid);
        Integer d = optionalInt(detail, "detail", 1, MAX_DETAIL);
        return cached(repository.lakeDepth(lake, d, optionalInt(limit, "limit", 1, MAX_LIMIT)));
    }

    @GetMapping("/shapes")
    public ResponseEntity<ApiResponse<JsonNode>> shapes(@RequestParam(required = false) String bbox,
                                                        @RequestParam(required = false) String zoom,
                                                        @RequestParam(required = false) String limit) {
        double[] box = MapController.parseBox(bbox);
        Integer z = optionalInt(zoom, "zoom", 0, MapController.MAX_ZOOM);
        if (z == null) {
            throw new InvalidDocumentException("zoom is required (0.." + MapController.MAX_ZOOM + ")");
        }
        return cached(repository.shapes(box[0], box[1], box[2], box[3], z, optionalInt(limit, "limit", 1, MAX_LIMIT)));
    }

    @GetMapping("/lake/{guid}/barriers")
    public ResponseEntity<ApiResponse<JsonNode>> lakeBarriers(@PathVariable String guid) {
        return cached(repository.lakeBarriers(RiverController.normalizeGuid(guid)));
    }

    @GetMapping("/barriers")
    public ResponseEntity<ApiResponse<JsonNode>> barriers(@RequestParam(required = false) String bbox,
                                                          @RequestParam(required = false) String limit) {
        double[] box = MapController.parseBox(bbox);
        return cached(repository.barriers(box[0], box[1], box[2], box[3], optionalInt(limit, "limit", 1, MAX_LIMIT)));
    }

    // ---- lake attachments (LakeMap editor) ------------------------------------------------------------------

    @GetMapping("/lake/{guid}/maps")
    public ApiResponse<JsonNode> maps(@PathVariable String guid) {
        return ApiResponse.ok(repository.maps(RiverController.normalizeGuid(guid)));
    }

    @GetMapping("/lake/{guid}/maps/{mapId}")
    public ApiResponse<JsonNode> map(@PathVariable String guid, @PathVariable String mapId) {
        String lake = RiverController.normalizeGuid(guid);
        int id = mapId(mapId);
        return ApiResponse.ok(found(repository.map(lake, id), lake, id));
    }

    /** The stored bytes, with envmap's {@code Content-Type} and (for downloads) {@code Content-Disposition}. */
    @GetMapping(value = "/lake/{guid}/maps/{mapId}/file", produces = MediaType.ALL_VALUE)
    public ResponseEntity<byte[]> mapFile(@PathVariable String guid, @PathVariable String mapId) {
        String lake = RiverController.normalizeGuid(guid);
        int id = mapId(mapId);
        EnvMapClient.FileReply file = repository.mapFile(lake, id);
        if (file == null) {
            throw notFound(lake, id);
        }
        return fileResponse(file);
    }

    private static ResponseEntity<byte[]> fileResponse(EnvMapClient.FileReply file) {
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .cacheControl(CacheControl.noCache().cachePrivate())
                .header("X-Content-Type-Options", "nosniff");
        if (file.contentDisposition() != null) {
            ok.header(HttpHeaders.CONTENT_DISPOSITION, file.contentDisposition());
        }
        return ok.body(file.bytes());
    }

    /** 201 when created, 200 when the same file or link was already attached (its id is returned). */
    @PostMapping(value = "/lake/{guid}/maps", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<JsonNode>> createMap(@PathVariable String guid,
                                                           @RequestBody(required = false) JsonNode body) {
        JsonNode result = repository.createMap(RiverController.normalizeGuid(guid), object(body));
        boolean created = result != null && "created".equals(result.path("status").asText());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(ApiResponse.ok(result));
    }

    /** Replaces the fields; no {@code data} keeps the stored file. 404 unknown, 409 duplicate. */
    @PatchMapping(value = "/lake/{guid}/maps/{mapId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> updateMap(@PathVariable String guid, @PathVariable String mapId,
                                           @RequestBody(required = false) JsonNode body) {
        String lake = RiverController.normalizeGuid(guid);
        int id = mapId(mapId);
        return ApiResponse.ok(found(repository.updateMap(lake, id, object(body)), lake, id));
    }

    @PostMapping("/lake/{guid}/maps/{mapId}/delete")
    public ApiResponse<JsonNode> deleteMap(@PathVariable String guid, @PathVariable String mapId) {
        String lake = RiverController.normalizeGuid(guid);
        int id = mapId(mapId);
        return ApiResponse.ok(found(repository.deleteMap(lake, id), lake, id));
    }

    // ---- water-body documents -------------------------------------------------------------------------------

    @GetMapping("/lake/{guid}/documents")
    public ApiResponse<JsonNode> documents(@PathVariable String guid) {
        return ApiResponse.ok(repository.documents(RiverController.normalizeGuid(guid)));
    }

    @GetMapping("/lake/{guid}/documents/{documentId}")
    public ApiResponse<JsonNode> document(@PathVariable String guid, @PathVariable String documentId) {
        String lake = RiverController.normalizeGuid(guid);
        int id = positiveId(documentId, "document id");
        return ApiResponse.ok(foundDocument(repository.document(lake, id), lake, id));
    }

    /** The stored bytes, with envmap's {@code Content-Type} and (for downloads) {@code Content-Disposition}. */
    @GetMapping(value = "/lake/{guid}/documents/{documentId}/file", produces = MediaType.ALL_VALUE)
    public ResponseEntity<byte[]> documentFile(@PathVariable String guid, @PathVariable String documentId) {
        String lake = RiverController.normalizeGuid(guid);
        int id = positiveId(documentId, "document id");
        return fileResponse(foundDocument(repository.documentFile(lake, id), lake, id));
    }

    /** 201 when created, 200 when the same file is already a document of this water body (its id is returned). */
    @PostMapping(value = "/lake/{guid}/documents", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<JsonNode>> createDocument(@PathVariable String guid,
                                                                @RequestBody(required = false) JsonNode body) {
        JsonNode result = repository.createDocument(RiverController.normalizeGuid(guid), object(body));
        boolean created = result != null && "created".equals(result.path("status").asText());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(ApiResponse.ok(result));
    }

    @PostMapping("/lake/{guid}/documents/{documentId}/delete")
    public ApiResponse<JsonNode> deleteDocument(@PathVariable String guid, @PathVariable String documentId) {
        String lake = RiverController.normalizeGuid(guid);
        int id = positiveId(documentId, "document id");
        return ApiResponse.ok(foundDocument(repository.deleteDocument(lake, id), lake, id));
    }

    // ---- regulation-zone shapes (admin only) -----------------------------------------------------------------

    private static final Pattern COUNTRY = Pattern.compile("[A-Za-z]{2}");
    private static final Pattern STATE = Pattern.compile("[A-Za-z0-9]{1,3}");

    @GetMapping("/zones")
    public ApiResponse<JsonNode> regulationZones(@RequestParam(required = false) String country,
                                                 @RequestParam(required = false) String state,
                                                 @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role);
        String c = code(country, COUNTRY, "country must be a 2-letter code (CA, US)");
        String s = code(state, STATE, "state must be the province / state code, 1-3 letters or digits (ON, AL)");
        if (s != null && c == null) {
            throw new InvalidDocumentException("state needs country");
        }
        return ApiResponse.ok(repository.regulationZones(c, s));
    }

    /** Every zone at a point, of one or both countries; give the point's country / state to keep one jurisdiction's. */
    @GetMapping("/zones/at")
    public ApiResponse<JsonNode> regulationZonesAt(@RequestParam(required = false) String lon,
                                                   @RequestParam(required = false) String lat,
                                                   @RequestParam(required = false) String country,
                                                   @RequestParam(required = false) String state,
                                                   @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role);
        double x = coordinate(lon, "lon", 180);
        double y = coordinate(lat, "lat", 90);
        String c = code(country, COUNTRY, "country must be a 2-letter code (CA, US)");
        String s = code(state, STATE, "state must be the province / state code, 1-3 letters or digits (ON, AL)");
        if (s != null && c == null) {
            throw new InvalidDocumentException("state needs country");
        }
        return ApiResponse.ok(repository.regulationZonesAt(x, y, c, s));
    }

    @GetMapping("/zones/{zoneId}")
    public ApiResponse<JsonNode> regulationZone(@PathVariable String zoneId,
                                                @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role);
        int id = positiveId(zoneId, "zone id");
        return ApiResponse.ok(foundZone(repository.regulationZone(id), id));
    }

    /** 201 when created; 409 when the zone of that country and state is already stored (envmap's message names it). */
    @PostMapping(value = "/zones", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<JsonNode>> createRegulationZone(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(repository.createRegulationZone(object(body))));
    }

    /** Changes the given fields (a missing or null field keeps the stored value). 404 unknown, 409 duplicate. */
    @PatchMapping(value = "/zones/{zoneId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> updateRegulationZone(@PathVariable String zoneId,
                                                      @RequestBody(required = false) JsonNode body,
                                                      @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role);
        int id = positiveId(zoneId, "zone id");
        return ApiResponse.ok(foundZone(repository.updateRegulationZone(id, object(body)), id));
    }

    @PostMapping("/zones/{zoneId}/delete")
    public ApiResponse<JsonNode> deleteRegulationZone(@PathVariable String zoneId,
                                                      @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role);
        int id = positiveId(zoneId, "zone id");
        return ApiResponse.ok(foundZone(repository.deleteRegulationZone(id), id));
    }

    // ---- map-zone shapes: administrative areas (admin only, 1.55.0) --------------------------------------------

    private static final java.util.Set<String> MAP_ZONE_LEVELS = java.util.Set.of("country", "state", "region", "county", "municipality");
    private static final int MAP_ZONE_MAX_LIMIT = 5000;
    private static final int MAP_ZONE_MAX_TEXT = 150;

    @GetMapping("/map-zones")
    public ApiResponse<JsonNode> mapZones(@RequestParam(required = false) String country,
                                          @RequestParam(required = false) String state,
                                          @RequestParam(required = false) String level,
                                          @RequestParam(required = false) String county,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(required = false) String limit,
                                          @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role, "Map zones");
        String c = code(country, COUNTRY, "country must be a 2-letter code (CA, US)");
        String s = code(state, STATE, "state must be the province / state code, 1-3 letters or digits (ON, AL)");
        String n = text(county, "county");
        if (s != null && c == null) {
            throw new InvalidDocumentException("state needs country");
        }
        if (n != null && s == null) {
            throw new InvalidDocumentException("county needs country and state");
        }
        Integer max = null;
        if (limit != null && !limit.isBlank()) {
            try {
                max = Integer.parseInt(limit.trim());
            } catch (NumberFormatException e) {
                max = -1;
            }
            if (max < 1 || max > MAP_ZONE_MAX_LIMIT) {
                throw new InvalidDocumentException("limit must be 1.." + MAP_ZONE_MAX_LIMIT);
            }
        }
        return ApiResponse.ok(repository.mapZones(c, s, level(level), n, text(q, "q"), max));
    }

    /** Every administrative area at a point: its country, state, county and municipality, as stored. */
    @GetMapping("/map-zones/at")
    public ApiResponse<JsonNode> mapZonesAt(@RequestParam(required = false) String lon,
                                            @RequestParam(required = false) String lat,
                                            @RequestParam(required = false) String country,
                                            @RequestParam(required = false) String level,
                                            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role, "Map zones");
        double x = coordinate(lon, "lon", 180);
        double y = coordinate(lat, "lat", 90);
        return ApiResponse.ok(repository.mapZonesAt(x, y,
                code(country, COUNTRY, "country must be a 2-letter code (CA, US)"), level(level)));
    }

    @GetMapping("/map-zones/{zoneId}")
    public ApiResponse<JsonNode> mapZone(@PathVariable String zoneId,
                                         @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role, "Map zones");
        int id = positiveId(zoneId, "zone id");
        return ApiResponse.ok(foundMapZone(repository.mapZone(id), id));
    }

    /** 201 when created; 409 when the area is already stored (envmap's message names it). The level / name rules are
     *  envmap's (400 with its message). */
    @PostMapping(value = "/map-zones", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<JsonNode>> createMapZone(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role, "Map zones");
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(repository.createMapZone(object(body))));
    }

    /** Changes the given fields (a missing or null field keeps the stored value). 404 unknown, 409 duplicate. */
    @PatchMapping(value = "/map-zones/{zoneId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<JsonNode> updateMapZone(@PathVariable String zoneId,
                                               @RequestBody(required = false) JsonNode body,
                                               @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role, "Map zones");
        int id = positiveId(zoneId, "zone id");
        return ApiResponse.ok(foundMapZone(repository.updateMapZone(id, object(body)), id));
    }

    @PostMapping("/map-zones/{zoneId}/delete")
    public ApiResponse<JsonNode> deleteMapZone(@PathVariable String zoneId,
                                               @RequestHeader(value = ViewerRole.HEADER, required = false) String role) {
        requireAdmin(role, "Map zones");
        int id = positiveId(zoneId, "zone id");
        return ApiResponse.ok(foundMapZone(repository.deleteMapZone(id), id));
    }

    private static String level(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (!MAP_ZONE_LEVELS.contains(trimmed)) {
            throw new InvalidDocumentException("level must be country, state, region, county or municipality");
        }
        return trimmed;
    }

    private static String text(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > MAP_ZONE_MAX_TEXT || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidDocumentException(name + " must be at most " + MAP_ZONE_MAX_TEXT
                    + " characters, without control characters");
        }
        return trimmed;
    }

    private static JsonNode foundMapZone(JsonNode node, int id) {
        if (node == null) {
            throw new ApiProblemException(HttpStatus.NOT_FOUND, "not_found", "No map zone " + id);
        }
        return node;
    }

    private static void requireAdmin(String role) {
        requireAdmin(role, "Regulation zones");
    }

    private static void requireAdmin(String role, String what) {
        if (ViewerRole.fromHeader(role) != ViewerRole.ADMIN) {
            throw new ApiProblemException(HttpStatus.FORBIDDEN, "forbidden", what + " are for admins only");
        }
    }

    private static double coordinate(String value, String name, double limit) {
        if (value == null || value.isBlank()) {
            throw new InvalidDocumentException("lon and lat are required");
        }
        try {
            double d = Double.parseDouble(value.trim());
            if (d >= -limit && d <= limit) {
                return d;
            }
        } catch (NumberFormatException ignored) {
            // falls through to the 400
        }
        throw new InvalidDocumentException(name + " must be a number -" + (int) limit + ".." + (int) limit);
    }

    private static String code(String value, Pattern pattern, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (!pattern.matcher(trimmed).matches()) {
            throw new InvalidDocumentException(message);
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    private static JsonNode foundZone(JsonNode node, int id) {
        if (node == null) {
            throw new ApiProblemException(HttpStatus.NOT_FOUND, "not_found", "No regulation zone " + id);
        }
        return node;
    }

    // ---- checks ---------------------------------------------------------------------------------------------

    private static ResponseEntity<ApiResponse<JsonNode>> cached(JsonNode doc) {
        return ResponseEntity.ok().cacheControl(LAYER_CACHE).body(ApiResponse.ok(doc));
    }

    private static int mapId(String value) {
        return positiveId(value, "map id");
    }

    private static int positiveId(String value, String name) {
        try {
            int id = Integer.parseInt(value.trim());
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // falls through to the 400
        }
        throw new InvalidDocumentException(name + " must be a positive integer");
    }

    private static Integer optionalInt(String value, String name, int min, int max) {
        if (value == null || value.isBlank()) {
            return null;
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

    private static JsonNode object(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidDocumentException("a JSON object body is required");
        }
        return body;
    }

    private static JsonNode found(JsonNode node, String lake, int id) {
        if (node == null) {
            throw notFound(lake, id);
        }
        return node;
    }

    private static <T> T foundDocument(T node, String lake, int id) {
        if (node == null) {
            throw new ApiProblemException(HttpStatus.NOT_FOUND, "not_found", "No document " + id + " on water body " + lake);
        }
        return node;
    }

    private static ApiProblemException notFound(String lake, int id) {
        return new ApiProblemException(HttpStatus.NOT_FOUND, "not_found", "No attachment " + id + " on water body " + lake);
    }
}

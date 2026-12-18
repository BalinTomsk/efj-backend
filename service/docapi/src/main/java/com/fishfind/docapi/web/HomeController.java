package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.repo.HomeRepository;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * {@code GET /api/v1/home?lakes=&fish=} (1.61.0): everything the website's home page ({@code Default.aspx}) read from
 * SQL Server itself, so the page reads only docapi. The page takes its lead articles from {@code /news/featured}
 * and asks here for the names behind the guids those articles carry, plus the "Latest Catch" card:
 *
 * <pre>{"lakes":[{"lake_id","lake_name"}],
 *  "fish":[{"fish_id","fish_name","fish_latin","fish_description","fish_image_id","fish_image_gender","fish_image_juvenile"}],
 *  "latestCatch":{fn_default_latest_catch_json fields, catch_memo_photo_pic = the card's picture, base64} | null}</pre>
 *
 * {@code lakes} and {@code fish} are comma-separated GUIDs (at most {@value #MAX_LAKES} and {@value #MAX_FISH}),
 * answered in the order asked, duplicates once; an unknown GUID is left out. Every answer is held 5 minutes
 * ({@code CachingHomeRepository}). Not role-gated: it shows what the public home page shows.
 */
@RestController
@RequestMapping(value = "/api/v1/home", produces = MediaType.APPLICATION_JSON_VALUE)
public class HomeController {

    static final int MAX_LAKES = 10;
    static final int MAX_FISH = 20;

    private final HomeRepository repository;

    public HomeController(HomeRepository repository) {
        this.repository = repository;
    }

    @GetMapping("")
    public ApiResponse<JsonNode> home(@RequestParam(required = false) String lakes,
                                      @RequestParam(required = false) String fish) {
        Set<String> lakeIds = guids("lakes", lakes, MAX_LAKES);
        Set<String> fishIds = guids("fish", fish, MAX_FISH);

        ObjectNode out = JsonNodeFactory.instance.objectNode();
        ArrayNode lakeArray = out.putArray("lakes");
        for (String id : lakeIds) {
            repository.lakeName(id).ifPresent(name ->
                    lakeArray.addObject().put("lake_id", id).put("lake_name", name));
        }
        ArrayNode fishArray = out.putArray("fish");
        for (String id : fishIds) {
            repository.fish(id).ifPresent(fishArray::add);
        }
        out.set("latestCatch", repository.latestCatch().map(c -> (JsonNode) c).orElse(NullNode.getInstance()));
        return ApiResponse.ok(out);
    }

    /** Validated, normalized (upper case, no braces) GUIDs in the order given, each once. */
    private static Set<String> guids(String name, String value, int max) {
        Set<String> ids = new LinkedHashSet<>();
        if (value == null || value.isBlank()) {
            return ids;
        }
        for (String part : value.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            if (p.startsWith("{") && p.endsWith("}")) {
                p = p.substring(1, p.length() - 1);
            }
            if (p.length() != 36) {
                throw new InvalidDocumentException(name + " must be comma-separated GUIDs");
            }
            try {
                ids.add(UUID.fromString(p).toString().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new InvalidDocumentException(name + " must be comma-separated GUIDs");
            }
            if (ids.size() > max) {
                throw new InvalidDocumentException(name + ": at most " + max + " GUIDs");
            }
        }
        return ids;
    }
}

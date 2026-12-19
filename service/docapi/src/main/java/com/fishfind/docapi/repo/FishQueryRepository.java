package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fishfind.docapi.web.FishController.FishSearchPage;

import java.util.List;

/**
 * Query repository for fish-page read operations, backed by SQL functions in the DB.
 * Separates HTTP/controller concerns from DB access logic, mirroring {@link NewsQueryRepository}.
 */
public interface FishQueryRepository {

    /**
     * Searches the species catalogue for a term, matching against the primary name, the Latin name, and
     * every alternative/common name — the same relevance-ranked lookup the Editor
     * {@code FishList.aspx} search box uses ({@code dbo.SearchFishList}). Results are ordered best match
     * first.
     *
     * @param query the (trimmed, non-blank) search term
     * @return the matching species list
     */
    FishSearchPage search(String query);

    /**
     * Resolves regional fish codes to Latin names for one province, backed by
     * {@code dbo.fn_fish_code_latin_json}.
     *
     * <p>Returns <b>one element per match, not per requested code</b> (no {@code TOP 1}); since 2026-08-18
     * {@code UK_fish_code (state, code)} allows one species per code per province, so a code normally
     * yields one element (BC {@code RB}, once Rock Bass and Rainbow Trout, is Rainbow Trout only). A code matching nothing still yields
     * exactly one element with a null {@code latin}, so the array never silently shrinks relative to the
     * request.
     *
     * @param country ISO-2 country code, or {@code null} for any (country is part of the key, but only
     *                {@code CA} exists today)
     * @param province the province/state code; required — a bare code has no meaning without it
     * @param codes the requested codes in caller order, or {@code null} for every code in the province
     * @return a JSON array of {@code {code, latin}} objects; never {@code null}
     */
    JsonNode codesToLatin(String country, String province, List<String> codes);

    /**
     * Resolves common fish names to their Latin names, backed by {@code dbo.fn_fish_latin_json}.
     *
     * <p>One element per requested name, <b>in the requested order</b>, each {@code {query, name, latin}}.
     * {@code query} echoes the caller's spelling so the response can be zipped back against the request;
     * a name that resolves to nothing keeps its slot with null {@code name}/{@code latin}, because
     * dropping it would shift every later element and mis-pair everything after the first miss.
     * Matching is a substring of the common or Latin name, so {@code "Walley"} resolves to
     * {@code "Walleye"}.
     *
     * @param names the requested names in caller order
     * @return a JSON array of {@code {query, name, latin}} objects; never {@code null}
     */
    JsonNode namesToLatin(List<String> names);

    /**
     * The water bodies where one species is recorded, each counted once, backed by
     * {@code dbo.fn_fish_water_bodies_json}. Used by the MCP tool {@code find_water_bodies_by_fish}.
     * The caller validates every argument; this passes them straight through.
     *
     * @param fishId         canonical species GUID
     * @param country        ISO-2 country code, or {@code null} for any
     * @param state          ISO-2 province/state code, or {@code null} for any
     * @param locType        water-body type bitmask (1 lake, 2 river, 64 creek, ...), or {@code null} for any
     * @param minProbability 0..100, applied to each water body's highest-probability record
     * @param limit          1..200 items to return; {@code total} still counts every match
     * @return {@code {total, limit, items:[{lakeId, lakeName, altName, frenchName, locType, CGNDB, CGNDM, country,
     *         state, probability}]}}, highest probability first; never {@code null}
     */
    JsonNode waterBodies(String fishId, String country, String state, Integer locType, int minProbability, int limit);

    /**
     * The water bodies where one species is recorded within a radius of a point, nearest first, backed by
     * {@code dbo.fn_fish_waters_near_json} (docapi 1.46.0, {@code GET /fish/{guid}/near}, envfish-droid P3-04).
     * The caller validates every argument.
     *
     * @param fishId   canonical species GUID
     * @param lat      latitude, -90..90
     * @param lon      longitude, -180..180
     * @param radiusKm 1..200
     * @param limit    1..100 items; {@code total} still counts every water body in the radius
     * @return {@code {fishId, lat, lon, radiusKm, limit, total, items:[{lakeId, lakeName, altName, locType, country,
     *         state, probability, distanceKm, sids}]}}; never {@code null}
     */
    JsonNode watersNear(String fishId, double lat, double lon, int radiusKm, int limit);

    /**
     * Everything known about one species, without images, backed by {@code dbo.fn_fish_info_json}. Used by
     * the MCP tool {@code get_fish} (1.27.0). The caller validates the GUID first.
     *
     * @param fishId canonical species GUID
     * @return the species document, or {@code null} for an unknown species
     */
    JsonNode info(String fishId);

    /**
     * The photos of one species for the fish page (docapi 1.32.0), default picture first, then newest first.
     * Backed by {@code dbo.fn_fish_image_gallery}, {@code dbo.fn_edit_fish_general} (which picks the default,
     * as the website's fish viewer does) and {@code dbo.fn_fish_image_info} (credits). No bytes.
     *
     * @param fishId canonical species GUID
     * @return a JSON array of {@code {imageId, isDefault, male, juvenile, author, source, link, label}}; never
     *         {@code null}, empty for a species without photos
     */
    JsonNode photos(String fishId);

    /**
     * The bytes of one photo of one species (docapi 1.32.0), {@code dbo.fn_fish_image_handler} limited to an
     * image that really belongs to the species (the function itself falls back to the newest one).
     *
     * @param fishId  canonical species GUID
     * @param imageId the {@code fish_image_id}
     * @return the image bytes, or {@code null} when that species has no such photo
     */
    byte[] photo(String fishId, int imageId);

    /**
     * The website's species catalogue grid ({@code Editor/FishList.aspx}, docapi 1.63.0), backed by
     * {@code dbo.fn_fish_species_list_json}: every species ({@code null} or 0) or those whose {@code fish_type} holds
     * the given bits, in name order.
     *
     * @param fishType the type bitmask (1 sport, 2 commercial, 4 invading, 8 aquarium), or {@code null} for all
     * @return {@code {items:[{num, fish_name, fish_latin, fish_id, has_image}]}}; never {@code null}
     */
    JsonNode speciesList(Integer fishType);

    /**
     * The same grid's search box (docapi 1.63.0), backed by {@code dbo.fn_fish_species_search_json}
     * ({@code dbo.SearchFishList}): name, Latin name and synonyms, best match first. A blank term matches every
     * species, as the page's search always did.
     *
     * @param term the search term, at most 64 characters
     * @return the same shape as {@link #speciesList}; never {@code null}
     */
    JsonNode speciesSearch(String term);

    /**
     * Everything one view of the website's {@code Resources/wfFishViewer.aspx} reads (docapi 1.65.0), backed by
     * {@code dbo.fn_fish_viewer_json}: {@code general}, {@code images} (no bytes), {@code has_document},
     * {@code habitat}, {@code zoo}, {@code spawn}, {@code spawn_detail} and {@code food}, under the SQL column names
     * the page used. Not cached on any layer: every call reads the database.
     *
     * @param fishId the species GUID (36-char)
     * @return the document, or {@code null} when no species has that id
     */
    JsonNode viewer(String fishId);
}

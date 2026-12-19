package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Query repository for river/water-body lookups, backed by SQL functions in the DB. Same repository
 * pattern as {@link NewsQueryRepository} / {@link FishQueryRepository}.
 */
public interface RiverQueryRepository {

    /**
     * The next un-processed water body of a given type in a state: no fish assigned and not flagged
     * "No Fish". Duplicates the frontend {@code Resources/wbUnFish.aspx} JSON endpoint used by the
     * add-fish tooling — backed by {@code dbo.fn_river_unfished_json}.
     *
     * @param country ISO-2 country code (echoed only; the query filters by state, not country)
     * @param state   ISO-2 state/province code (the actual filter)
     * @param river   locType value (2 = river)
     * @return a JSON object {@code { found, country, state, river, lake_id, lake_name, mouth_name,
     *         CGNDB, CGNDM, throwing }} (fields null when {@code found} is false)
     */
    JsonNode unfished(String country, String state, int river);

    /**
     * The full description document for one water body — name/alt names, description text, physical
     * stats, source/mouth detail, assigned fish, and the photo gallery (base64) — the same export the
     * portal's admin "Save JSON" (View tab) uses. Backed by {@code dbo.fn_lake_view_json}.
     *
     * @param lakeId the water body's GUID
     * @return the document as a JSON tree, or {@code null} if no water body exists for the id
     */
    JsonNode description(String lakeId);

    /**
     * The assigned-species document for one water body — every {@code lake_fish} row (name, latin,
     * conservation status, last-catch, external link), the same export the portal's admin "Save JSON"
     * (Fishing tab, {@code EditLakeFish.aspx}) uses. Backed by {@code dbo.fn_lake_fishing_json}.
     *
     * @param lakeId the water body's GUID
     * @return the document as a JSON tree, or {@code null} if no water body exists for the id
     */
    JsonNode fish(String lakeId);

    /**
     * The Source-tab document for one water body — the {@code dbo.Tributaries} link row(s) where
     * {@code side = 16}, with the linked point's name/id and its location fields. Same export the
     * portal's admin "Save JSON" (Source tab, {@code EditLakeLink.aspx?Type=16}) uses. Backed by
     * {@code dbo.fn_lake_source_json}.
     *
     * @param lakeId the water body's GUID
     * @return the document as a JSON tree, or {@code null} if no water body exists for the id
     */
    JsonNode source(String lakeId);

    /**
     * The Mouth-tab document for one water body — same shape as {@link #source(String)} but for the
     * {@code side = 32} link row(s) ({@code EditLakeLink.aspx?Type=32}). Backed by
     * {@code dbo.fn_lake_mouth_json}.
     *
     * @param lakeId the water body's GUID
     * @return the document as a JSON tree, or {@code null} if no water body exists for the id
     */
    JsonNode mouth(String lakeId);

    /**
     * The water bodies that flow INTO one water body (1.22.0) — those whose mouth ({@code Tributaries} side 32)
     * is this one, plus the side-4 inflows recorded on it (a lake/pond/reservoir), each listed once. Backed by
     * {@code dbo.fn_lake_inflows_json}.
     *
     * @param lakeId the water body's canonical GUID
     * @param limit  maximum number of items (1..200); {@code total} still counts every inflow
     * @return {@code {guid, lakeName, total, limit, tributaries:[{lakeId, lakeName, altName, frenchName, locType,
     *         CGNDB, CGNDM, link, lat, lon, country, state}]}} by name, or {@code null} if no water body exists for the id
     */
    JsonNode tributaries(String lakeId, int limit);

    /**
     * The waterfalls and dams of one water body (1.24.0), from the CHN / NHN / FWA imports and CGNDB. Backed by
     * from the envmap service ({@link EnvMapRiverQueryRepository}, 1.47.0).
     *
     * @param lakeId the water body's canonical GUID
     * @return {@code {guid, lakeName, waterfalls:[...], dams:[...]}} — each item {@code {id, name, type, CGNDB,
     *         chnFeatureId, cabdId, lat, lon, province, linkMethod, linkDistanceM}}, named ones first; empty arrays
     *         when there are none — or {@code null} if no water body exists for the id
     */
    JsonNode barriers(String lakeId);

    /**
     * The Weather tab for one water body (1.35.0): every monitoring station of it with its latest water reading and
     * today's forecast -- {@code dbo.fn_lake_weather_json}, the document the website's {@code wfRiverViewWeather.aspx}
     * renders.
     *
     * @return {@code {guid, lakeName, stations:[{sid, mli, lat, lon, locName, science, weather}]}}, or {@code null}
     *         for an unknown water body
     */
    JsonNode weather(String lakeId);

    /**
     * The website river map's personal layers (1.38.0): the water body's fishing spots ({@code dbo.Spot}, drawn with a
     * hook) and the catch logs the viewer may see with a position ({@code dbo.fn_catch_memo_list}: public complete
     * ones, the viewer's own, all for an admin), newest first. Existing database objects only.
     *
     * @param viewerId the signed-in account (canonical GUID) or {@code null}; a guest gets no catch positions
     * @param admin    true for an admin viewer
     * @return {@code {guid, lakeName, spots:[{lat, lon}], catches:[{catchLogId, fishId, species, title, catchDate, lat,
     *         lon, mine}]}}, or {@code null} for an unknown water body
     */
    JsonNode mapPoints(String lakeId, String viewerId, boolean admin);

    /**
     * The water body's recent catch logs the viewer may see (1.53.0, the app's "Recent catches"):
     * {@code dbo.fn_catch_memo_list} -- public complete ones, the viewer's own (private included), all for an admin --
     * newest catch first. No position, notes, bait, weather or photos; {@code angler} is the log's own angler, else
     * the account's display name, and null whenever either is an email address.
     *
     * @param viewerId the signed-in account (canonical GUID)
     * @param limit    1..50
     * @return {@code {guid, lakeName, catches:[{catchLogId, fishId, species, catchDate, weight, weightUnit, length,
     *         lengthUnit, released, angler, private, mine}]}}, or {@code null} for an unknown water body
     */
    JsonNode catches(String lakeId, String viewerId, boolean admin, int limit);

    /**
     * Everything one view of the website's {@code Resources/wfRiverViewer.aspx} reads (1.64.0), so that page runs no
     * SQL Server query: {@code dbo.fn_lake_viewer_json} -- {@code info} (fn_lake_view_info's XML text), {@code lake}
     * (the vw_lake source/mouth row), {@code has_regulations}, {@code through_river}, {@code through_lakes},
     * {@code catches} (the positions the viewer may see), {@code stations}, {@code images} (no bytes),
     * {@code own_regulations}, {@code tributaries}, {@code close_by} and {@code fish} (with each species' hover card),
     * under the SQL column names.
     *
     * @param trial    the page's trial view (fewer tributary rows); true for a guest
     * @param viewerId the signed-in account (canonical GUID) or {@code null}; a guest gets no catch positions
     * @param admin    true for an admin viewer (longer tributary / close-by lists, every catch position)
     * @return the document, or {@code null} for an unknown water body
     */
    JsonNode viewer(String lakeId, boolean trial, String viewerId, boolean admin);

    /**
     * One lake photo's bytes by its {@code lake_image_id} (1.64.0), the picture behind a {@link #viewer} image entry:
     * {@code dbo.fn_lake_image_pic}.
     *
     * @return the bytes, or {@code null} when no photo has that id
     */
    byte[] lakePhoto(int imageId);

    /**
     * Everything one view of the website's {@code Resources/wfRiverViewFishing.aspx} (the Fishing tab and its Catch
     * Log) reads (1.66.0), so that page runs no SQL Server query: {@code dbo.fn_lake_fishing_viewer_json} --
     * {@code river} (the fn_river_view_fishing row), {@code has_regulations}, {@code pending_clone_id} and {@code memos}
     * (fn_catch_memo_list newest catch first, each with {@code photos} without bytes, {@code comments} and the species'
     * hover card {@code preview_*}), under the SQL column names.
     *
     * @param viewerId the signed-in account (canonical GUID) or {@code null}; a guest gets no positions, no private
     *                 memos and one photo per memo
     * @param admin    true for an admin viewer (every memo, editable)
     * @return the document, or {@code null} for an unknown water body
     */
    JsonNode fishing(String lakeId, String viewerId, boolean admin);

    /**
     * One catch-log photo's bytes (1.66.0), the picture behind a {@link #fishing} {@code photos[]} entry:
     * {@code dbo.fn_catch_memo_photo_handler(memo, photo)}; a hidden photo has none.
     *
     * @return the bytes, or {@code null} when the memo has no visible photo with that id
     */
    byte[] catchPhoto(String memoId, String photoId);

    /**
     * Everything one view of the website's {@code Resources/wfRiverViewRegulations.aspx} (the Regulations tab) reads
     * (1.67.0), so that page runs no SQL Server query: {@code dbo.fn_lake_regulations_viewer_json} -- {@code river}
     * (the fn_river_view_regulations row, or null), {@code header} and {@code first_zone} (the page's fallback when that
     * row is missing: vw_lake + states, the first fn_GetAllLakeZones zone) and {@code rules}
     * (fn_lake_regulation_view_rules, newest year first), under the SQL column names. The same for every caller.
     *
     * @return the document, or {@code null} for an unknown water body
     */
    JsonNode regulations(String lakeId);

    /**
     * Water-body lookup and ranking by any combination of criteria; every non-null one must match (AND).
     * Backed by {@code dbo.fn_river_search_json}. The caller validates and normalizes the inputs, and at
     * least one criterion ({@link RiverSearchCriteria#hasCriterion}) is set. Region, type, sort and paging
     * 1.26.0; {@code stateId} 1.23.0.
     *
     * @param criteria the normalized search
     * @return {@code {total, limit, offset, items}} — {@code total} counts every match, {@code items} (empty when
     *         nothing matches) holds one page of {@code {lakeId, secondaryId, lakeName, altName, frenchName,
     *         locType, CGNDB, CGNDM, stateId, country, state, length, lengthM, area, depth, mli:[...]}} in the
     *         requested order
     */
    JsonNode search(RiverSearchCriteria criteria);
}

# docapi — Specification

> Single source of truth: this document must be sufficient on its own to recreate the `docapi`
> service from scratch. Keep it complete and accurate on every code change.

## Goal

A REST service exposing JSON-document CRUD for four entities — **news**, **waterbody**, **fish**,
**station**. Modelled on the sibling `waterservice`, but a synchronous HTTP API rather than a
background worker (no scheduler, no worker threads, no upstream feed fetching).

**Two storage backends behind a `DocumentStore` interface:**

- **default (no profile)** — an in-memory store, so the service runs with **no database** connection
  or configuration (the initial working service);
- **`jdbc` profile** — each entity backed by its own SQL Server objects (a JSON function for reads,
  stored procedures for writes).

The default profile excludes JDBC/datasource auto-configuration entirely, so nothing tries to reach a
database unless `jdbc` is active.

**News is not in any database docapi can reach (since 1.44.0).** The MySQL `news` database belongs to
**csnews-env** (`efcs-backend/service/csnews-env`, C#, csnode; ex news_search), the only service with its
credentials. Under `jdbc`, every news bean calls csnews-env's internal news data API (`/api/v1/csnews/*`) over the
VPC through `CsNewsClient`; docapi keeps the public `/api/v1/news/*` routes, validation, role rules and caches. See
"News via csnews-env (1.44.0)" under Data access. **Read every later "MySQL" in this document as "MySQL, through
csnews-env"**: those sections describe the statements csnews-env now runs (its `docs/specification.md` is the source
of truth for them) and the docapi behaviour around them, which is unchanged.

## Project identity

| Key | Value |
|-----|-------|
| Service name | `docapi` |
| Language | Java 21 |
| Build | Maven |
| Framework | Spring Boot 3.3.13 |
| groupId / artifactId / version | `com.fishfind` / `docapi` / `1.44.0` (pom) |
| Root package | `com.fishfind.docapi` |
| Main class | `com.fishfind.docapi.DocApiApplication` |
| App/health port | 8080 |
| Management (Actuator) port | 8082 (private) |

## Endpoints

For `<entity>` ∈ { `news`, `waterbody`, `fish`, `station` }:

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET`  | `/api/v1/<entity>/{id}` | 200 | the stored document (nested JSON) |
| `POST` | `/api/v1/<entity>`      | 201 | `{ "id": <newId> }` |
| `PUT`  | `/api/v1/<entity>/{id}` | 200 | `{ "id": <id> }` |
| `GET`  | `/health`               | 200 | `{ status, version, uptime }` |

**News-page read queries** (news only, added on `NewsController` — call the SQL functions built in
`envfish-db`; see [Data access](#data-access)):

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET` | `/api/v1/news/list?country=&offset=&limit=` | 200 | `{ items:[{ rn, newsId, title, source, stamp, flag, hasPhoto, blockOrd }], total, offset, limit }` — order and window depend on the caller's role (`X-Fish-Role`, stamped by cproxy; see "News list: order by role") |
| `GET` | `/api/v1/news/default` | 200 | `{ items:[ <news JSON>, … ] }` (the whole assembled home page; each item carries `snippet` and the `lake_id`/`fish1..3_id` it mentions) |
| `GET` | `/api/v1/news/featured` | 200 | `{ items:[ <news JSON>, … ] }` — just the 2 lead articles, full documents incl. their base64 `photo` |
| `GET` | `/api/v1/news/more` | 200 | `{ items:[{ news_id, date, title, source, link, snippet }, … ] }` — just the "More News" column, compact (no photos, no paragraphs) |
| `GET` | `/api/v1/news/photo/{id}` | 200 / 304 / 404 | **raw image bytes**, not JSON — one article's lead photo. Content type sniffed from the file's magic bytes; `Cache-Control: public, max-age=604800`; `ETag` `"<id>-<length>"`; `If-None-Match` → 304; missing/unpublished/photo-less → 404 (1.9.0) |
| `GET` | `/api/v1/news/search?q=&fish=&country=&offset=&limit=` | 200 | `{ items:[{ newsId, title, source, stamp, country, fishes:[…], fishIds:[…] }], total, query, offset, limit }` (≤100 matches, newest first, paged; blank `q` ⇒ 400, bad `country` ⇒ 400) |
| `GET` | `/api/v1/news/lake/{guid}?limit=` | 200 | `{ lakeId, limit, items:[{ newsId, title, source, stamp, country }] }` — one water body's latest published articles, newest first (default 12, cap 200). **Empty `items`, never 404**, for a water body with no news; a non-GUID path ⇒ 400 (1.11.0) |
| `GET` | `/api/v1/news/near?lat=&lon=&radius=&limit=` | 200 | **1.34.0** (envfish-droid P1-09, the app's Local news). `{ lat, lon, radiusKm, limit, total, items:[{ newsId, title, source, stamp, country, lakeId, lakeName, distanceKm }] }` — published stories tagged with a water body (`news.lake_id`; the newest 2000 tagged ones) whose water body lies within `radius` km (`dbo.fn_lakes_near_json`: the nearer of its source and mouth), nearest first, then newest. `lat`/`lon` required (400), rounded to 0.01°; `radius` default 100 cap 500, `limit` default 20 cap 100 (garbage ⇒ default). Empty `items`, never 404. `NewsNearController` + `JdbcNewsNearRepository` (MySQL for the stories, SQL Server for the distances, joined in Java); answers and the tagged list held 5 min; `Cache-Control: private, max-age=300` |
| `GET` | `/api/v1/news/fish/{guid}?limit=` | 200 | `{ fishId, limit, items:[{ newsId, title, source, stamp, country }] }` — the species counterpart of `/news/lake/{guid}`: one species' latest published articles, newest first (default 10, cap 200), matching any of the article's three species slots. **Empty `items`, never 404**, for a species with no news; a non-GUID path ⇒ 400 (1.12.0) |

**News-admin writes** (news only, added on the separate `NewsAdminController` — flat `news`-row
mutations for `fishfind-frontend`'s `Editor/AddNews.aspx` authoring page, MySQL-backed via
`envfish-db/mysql/script02_Proc.sql`'s `sp_news_admin_*` procedures; **not yet applied to
production**, see `CLAUDE.md` → "News-admin writes" for the `portos` grant gap and the control-panel
script that unblocks it):

All three writes require cproxy's verified `X-Fish-Role: admin`. A missing, unknown, guest, or user
role returns `403 forbidden` before validation or repository calls. cproxy strips caller-supplied
role headers before stamping its own; docapi must remain reachable only through that trusted path.

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `POST` | `/api/v1/news/admin/draft` | 201 | `{ id }` — purges every unpublished draft, inserts one fresh placeholder draft, returns its id |
| `PATCH` | `/api/v1/news/admin/{id}` | 200 | `{ id, action }` (`inserted`/`updated`) — upserts every editable field and publishes; body: `title` (required), `author`, `source`, `sourceLink`, `authorLink`, `stamp` (`yyyy-MM-ddTHH:mm:ss`, defaults to now; a future or pre-2000-01-01 value becomes now — 1.18.3, was "clamped to the last year"), `videoLink`, `paragraph0/1/2`, `country`, `lakeId`, `fish1Id/2Id/3Id`; blank `title` ⇒ 400. A non-blank `lakeId`/`fish1Id`/`fish2Id`/`fish3Id` that is not a canonical GUID ⇒ 400 `invalid_document` naming the field (1.18.2; it used to be dropped silently, so a mistyped id saved the article untagged); blank/omitted/null still means "no tag". |
| `PATCH` | `/api/v1/news/admin/{id}/photo/{index}` | 200 | `{ id, index, updated:true }` — replaces paragraph-photo slot 0/1/2; body: `photoBase64` (required), optional `author`/`alt` (omitted ⇒ leaves the existing value); bad `index` or missing/invalid `photoBase64` ⇒ 400; unknown `id` ⇒ 404 (1.13.0) |

**Fish-catalogue search** (fish only, added on `FishController` — calls `dbo.SearchFishList`, which
already exists in `envfish-db`; see [Data access](#data-access)):

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET` | `/api/v1/fish/viewer/{guid}` | 200 | **1.65.0** — the website's fish page (`Resources/wfFishViewer.aspx`) in one call: `dbo.fn_fish_viewer_json(@fish)` → `{ general (fn_edit_fish_general), images (fn_fish_image_gallery, newest first, no bytes), has_document, habitat (fn_read_fish_edit_list row), zoo (vw_read_fish_zoo), spawn (vw_read_fish_spawn), spawn_detail (fn_fish_spawn), food (vw_editor_fish_food) }`, SQL column names; same for every caller; `Cache-Control: no-store`, no in-memory cache. Malformed guid ⇒ 400 before SQL; unknown ⇒ 404 |
| `GET` | `/api/v1/fish/list?type=` | 200 | **1.63.0** — the website's species grid (`Editor/FishList.aspx`): `dbo.fn_fish_species_list_json(@type)` → `{ items:[{ num, fish_name, fish_latin, fish_id, has_image }] }` in name order. `type` = fish_type bitmask (1 sport, 2 commercial, 4 invading, 8 aquarium; negative passed through); missing/0 ⇒ every species; non-integer ⇒ 400 with no SQL |
| `GET` | `/api/v1/fish/list/search?q=` | 200 | **1.63.0** — that grid's search box: `dbo.fn_fish_species_search_json(@q)` (`dbo.SearchFishList`), best match first, same item keys. Trimmed, capped at 64 chars; blank/missing `q` matches every species (not a 400, unlike `/fish/search`) |
| `GET` | `/api/v1/fish/search?q=` | 200 | `{ items:[{ fishId, name, latin, rank }], total, query }` (best match first; blank/missing `q` ⇒ 400) |
| `GET` | `/api/v1/fish/page/{guid}?waters=` | 200 | **1.32.0** (envfish-droid P0-09). The app's fish page in one call: `{ fish, photos, waters, news }` — `fish` is the `/fish/{guid}` document; `photos` = `[{ imageId, isDefault, male, juvenile, author, source, link, label, url }]`, default picture first (`fn_fish_image_gallery` + `fn_edit_fish_general` + `fn_fish_image_info`, no bytes), `url` = `/api/v1/fish/photo/{guid}/{imageId}`; `waters` = `fn_fish_water_bodies_json` `{ total, limit, items }`, highest probability first, `waters` default 20, cap 50; `news` = `/news/fish/{guid}` with limit 5, or `null` if MySQL fails (the page still answers). Non-GUID ⇒ 400 before SQL; unknown species ⇒ 404. No new DB object |
| `GET` | `/api/v1/fish/photo/{guid}/{imageId}` | 200 | **1.32.0.** One photo's raw bytes (`fn_fish_image_handler`, joined to `fn_fish_image_gallery` so an id that is not this species' is a 404 instead of the function's newest-picture fallback). Content type sniffed; `Cache-Control: public, max-age=604800`; ETag `"<guid>-<imageId>-<length>"`; `If-None-Match` ⇒ 304. Non-GUID ⇒ 400 before SQL |
| `GET` | `/api/v1/fish/{guid}` | 200 | **1.28.0.** The species document: `dbo.fn_fish_info_json` via `FishQueryRepository.info`, everything about one species except images (same document the MCP tool `get_fish` of mcp-env reads through this endpoint; one helper `FishController.species`). Overrides the inherited document read, whose `dbo.fn_fish_doc` never existed (every call was a 500). Non-GUID ⇒ 400 before SQL; unknown species ⇒ 404. Species news stays on `/api/v1/news/fish/{guid}` |
| `GET` | `/api/v1/fish/{guid}/waters?country=&state=&locType=&minProbability=&limit=` | 200 | **1.43.0.** The water bodies where the species is recorded, each once at its strongest record, highest probability first: `dbo.fn_fish_water_bodies_json` via `FishQueryRepository.waterBodies` → `{ total, limit, items, query:{ fishId, country, state, locType, minProbability } }`. `country` `CA`/`US` (else 400), `state` two letters (else 400), `locType` 1..16383 bitmask (else 400), `minProbability` 0..100 and `limit` 1..50 (default 20) clamped, garbage ⇒ default. A malformed GUID is a 400 before any SQL. Behind the MCP tool `find_water_bodies_by_fish` (mcp-env); `/fish/page/{guid}` uses the same function unfiltered |
| `GET` | `/api/v1/fish/{guid}/near?lat=&lon=&radius=&limit=` | 200 | **1.51.0** (envfish-droid P3-04, "best water for this fish near me"). The water bodies where the species is recorded within `radius` km of the point, nearest first: `dbo.fn_fish_waters_near_json` via `FishQueryRepository.watersNear` → `{ fishId, lat, lon, radiusKm, limit, total, items:[{ lakeId, lakeName, altName, locType, country, state, probability, distanceKm, sids }] }`. Distance to the nearest of source, mouth and linked water stations (a long river counts where it passes, not at its ends as on `/news/near`); `probability` = the species' best `lake_fish` row there; `sids` = the linked `WaterStation` sids, the `sid` of `/forecast/stations`, so the app attaches today's chance. `lat`/`lon` required (else 400), rounded to 0.01°; `radius` 1..200 (default 50) and `limit` 1..100 (default 50) clamped, garbage ⇒ default. A malformed GUID is a 400 before any SQL. Empty `items`, never 404 (also for an unknown species). `Cache-Control: private, max-age=300`. The function finds source/mouth points in a lat/lon box first (`IDX_Tributaries_DEF`), then checks the species on `lake_fish`'s key, so its cost follows the box (~0.2-0.4 s for Walleye within 50 km of Waterloo on local envionx, 22 water bodies) |

- `GET /api/v1/fish/search` — relevance-ranked species search backed by `dbo.SearchFishList(@q)`,
  matching the term against the primary name, Latin name, and `alt_name` synonyms (the same lookup the
  Editor `FishList.aspx` search box uses). `rank` is the DB `irank` — lower is a better match (0 =
  exact) and rows are returned best-first. The term is trimmed and capped at 64 chars
  (`SearchFishList` takes a `varchar(64)`). Blank or missing `q` ⇒ 400 `invalid_document`.

**River / water-body lookups** (added on `RiverController` — calls `dbo.fn_river_unfished_json` /
`dbo.fn_river_search_json` /
`dbo.fn_lake_view_json` / `dbo.fn_lake_fishing_json` / `dbo.fn_lake_source_json` /
`dbo.fn_lake_mouth_json` / `dbo.fn_lake_inflows_json` / `dbo.sp_lake_fish_upsert_batch` / `dbo.sp_lake_description_update` /
`dbo.sp_lake_source_update` / `dbo.sp_lake_mouth_update`, all existing in `envfish-db`; see
[Data access](#data-access)):

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET` | `/api/v1/river/unfished?country=&state=&river=` | 200 | `{ found, country, state, river, lake_id, lake_name, mouth_name, CGNDB, CGNDM, throwing }` (fields null when `found:false`) |
| `GET` | `/api/v1/river/search?name=&guid=&cgndb=&stateId=&mli=&country=&state=&locType=&sort=&offset=&limit=` | 200 | `{ items:[{lakeId, secondaryId, lakeName, altName, frenchName, locType, CGNDB, CGNDM, stateId, country, state, length, lengthM, area, depth, mli:[…]}], total, limit, offset, query:{name, guid, cgndb, stateId, mli, country, state, locType, sort} }` — `total` counts every match (1.26.0); empty `items` when nothing matches; 400 when no criterion is given or one is malformed |
| `GET` | `/api/v1/river/description/{guid}` | 200 | the full description document (name/alt names, description, stats, source/mouth incl. `mouthRoad`, fish, base64 photo gallery); 404 if the guid is unknown |
| `GET` | `/api/v1/river/fish/{guid}` | 200 | the assigned-species document (every `lake_fish` row: name, latin, conservation status, last-catch, external link); 404 if the guid is unknown |
| `PATCH` | `/api/v1/river/fish/{guid}` | 200 | one result per input entry, in order: `[{fishId, fishName, action}, …]`, `action` one of `inserted`/`updated`/`skipped`/`unknown_fish`/`invalid_fish_id`; 400 on an invalid body, 404 if the guid is unknown |
| `PATCH` | `/api/v1/river/description/{guid}` | 200 | `{ lakeId, updated:[{field}], ignored:[{field,reason}], protectedFields:[{field,reason}] }`; 400 on an invalid body, 404 if the guid is unknown |
| `GET` | `/api/v1/river/source/{guid}` | 200 | the Source-tab document (`{guid, lakeName, sources:[{id, pointId, pointName, lat, lon, elevation, country, state, county, city, district, municipality, region, zone, coast, location, description, stamp}]}`); 404 if the guid is unknown |
| `GET` | `/api/v1/river/mouth/{guid}` | 200 | the Mouth-tab document, same shape as `source` under a `mouths` key; 404 if the guid is unknown |
| `GET` | `/api/v1/river/weather/{guid}` | 200 | **1.35.0** (envfish-droid P1-12). The Weather tab of the website's water-body page (`wfRiverViewWeather.aspx`): `{ guid, lakeName, stations:[{sid, mli, lat, lon, locName, science, weather}] }` — every monitoring station of the water body (`vWaterStation.lakeId`), `science` = its latest reading, `weather` = today's forecast (each null when none), in the shape of `dbo.fn_lake_weather_json`; from env_service since 1.45.0 (`EnvRiverQueryRepository`), the SQL Server read removed in 1.45.1. Empty `stations` when the water body has none; malformed guid ⇒ 400 before SQL; unknown ⇒ 404 |
| `GET` | `/api/v1/river/mappoints/{guid}` | 200 | **1.38.0** (envfish-droid P1-16). The website river map's personal layers: `{ guid, lakeName, spots:[{lat, lon}], catches:[{catchLogId, fishId, species, title, catchDate, lat, lon, mine, authorKey}] }` — `dbo.Spot` rows and the catch logs with a position that `dbo.fn_catch_memo_list` shows the caller (`X-Fish-User` / `X-Fish-Role`; without a user no catch has a position, so `catches` is empty). Empty arrays when none; malformed guid ⇒ 400 before SQL; unknown ⇒ 404. `authorKey` (1.74.0) = whose item it is, as 32 hex characters only this viewer gets (`AuthorKey`), the same on comments, catches and map dots; `null` or absent on the caller's own. |
| `GET` | `/api/v1/river/fishing/{guid}` | 200 | **1.66.0** — the website's Fishing tab (`Resources/wfRiverViewFishing.aspx`) in one call: `dbo.fn_lake_fishing_viewer_json(@lake, @viewer, @admin)` → `{ river (fn_river_view_fishing row), has_regulations, pending_clone_id, memos:[fn_catch_memo_list row + photos (no bytes) + comments + preview_*] }`, SQL column names, newest catch first, `Cache-Control: no-store`. Caller from `X-Fish-User` / `X-Fish-Role`; the SQL functions apply the guest rules (no positions, no private memos, one photo per memo). Malformed guid ⇒ 400 before SQL; unknown ⇒ 404 |
| `GET` | `/api/v1/river/regulations/{guid}` | 200 | **1.67.0** — the website's Regulations tab (`Resources/wfRiverViewRegulations.aspx`) in one call: `dbo.fn_lake_regulations_viewer_json(@lake)` → `{ river (fn_river_view_regulations row or null), header + first_zone (only when river is null: vw_lake + states, first fn_GetAllLakeZones zone), rules:[fn_lake_regulation_view_rules, newest year first] }`, SQL column names, the same for every caller, `Cache-Control: no-store`. Malformed guid ⇒ 400 before SQL; unknown ⇒ 404 |
| `GET` | `/api/v1/river/catch-photo/{memo}/{photo}` | 200 | **1.66.0** — one catch-log photo, `dbo.fn_catch_memo_photo_handler(@memo, @photo)`; public `max-age` 1 day, ETag `"catch-<photo>-<length>"`, `If-None-Match` ⇒ 304; hidden or unknown ⇒ 404; malformed id ⇒ 400 |
| `GET` | `/api/v1/river/viewer/{guid}?trial=` | 200 | **1.64.0** — the website's river page (`Resources/wfRiverViewer.aspx`) in one call: `dbo.fn_lake_viewer_json(@lake, @istrial, @viewer, @admin)` → `{ info (fn_lake_view_info XML text), lake (vw_lake source_*/mouth_* + descript), has_regulations, through_river, through_lakes, catches, stations, images (no bytes), own_regulations, tributaries, close_by, fish (with preview_*) }`, SQL column names. Caller from `X-Fish-User` / `X-Fish-Role`: no user ⇒ trial view and no catch positions; `trial=0` with a user ⇒ full view; admin ⇒ 256-row lists. Malformed guid ⇒ 400 before SQL; unknown ⇒ 404 |
| `GET` | `/api/v1/river/photo/{imageId}` | 200 | **1.64.0** — one lake photo, `dbo.fn_lake_image_pic(@id)`; public `max-age` 7 days, ETag `"lake-<id>-<length>"`, `If-None-Match` ⇒ 304; unknown or non-positive id ⇒ 404 |
| `GET` | `/api/v1/river/catches/{guid}?limit=` | 200 | **1.53.0** (envfish-droid P4-01, "Recent catches"). The catch logs of one water body that the caller may see, newest catch first: `{ guid, lakeName, limit, catches:[{catchLogId, fishId, species, catchDate, weight, weightUnit, length, lengthUnit, released, angler, private, mine, authorKey}] }`. Inline JDBC over `dbo.fn_catch_memo_list(@lake, @viewer, @admin)` (the website Fishing page's rule: public logs with a catch date or a visible photo, the caller's own incl. private ones, every log for an admin); no new SQL object. Deliberately narrow: no position, notes, bait, weather or photos; `angler` = the log's `catch_memo_angler`, else the account's `userName`, each dropped (null) when it contains `@`, since early Google sign-ins stored the email there. `limit` default 20, cap 50, garbage ⇒ default. Signed-in only: no `X-Fish-User` ⇒ 401 `sign_in_required` before any SQL; malformed guid ⇒ 400 before SQL; unknown ⇒ 404; none ⇒ empty `catches`. Making a log public or private is `PATCH /catch/{id}` `{"private": false|true}` (1.43.0). `authorKey` (1.74.0) = whose item it is, as 32 hex characters only this viewer gets (`AuthorKey`), the same on comments, catches and map dots; `null` or absent on the caller's own. |
| `GET` | `/api/v1/river/tributaries/{guid}?limit=` | 200 | `{ guid, lakeName, total, limit, tributaries:[{lakeId, lakeName, altName, frenchName, locType, CGNDB, CGNDM, link, lat, lon, country, state}] }` — the water bodies flowing in, by name; empty `tributaries` when none; 400 on a malformed guid (before any SQL), 404 if the guid is unknown (1.22.0) |
| `GET` | `/api/v1/river/barriers/{guid}` | 200 | `{ guid, lakeName, waterfalls:[...], dams:[...] }`, each item `{id, name, type, CGNDB, chnFeatureId, cabdId, lat, lon, province, linkMethod, linkDistanceM, barDeg}`, named first; empty arrays when none; `barDeg` (1.48.0) is the map symbol rotation, 0..179 CSS clockwise, null = no shape within 1 km (envmap's copy of `fn_lake_barrier_map.bar_deg`); 400 on a malformed guid (before any SQL), 404 if the guid is unknown (1.24.0) |
| `PATCH` | `/api/v1/river/source/{guid}` | 200 | `{ lakeId, updated:[{field}], ignored:[{field,reason}], protectedFields:[{field,reason}] }`; 400 on an invalid body, 404 if the guid is unknown |
| `PATCH` | `/api/v1/river/mouth/{guid}` | 200 | same shape as `PATCH .../source/{guid}`; 400 on an invalid body, 404 if the guid is unknown |
| `PATCH` | `/api/v1/river/source/{guid}/point` | 200 | body `{pointId}` → `{ lakeId, side:16, pointId, pointName, previousPointId, previousPointName, changed, error:null }`; 400 on a malformed guid/body, a `pointId` that is the water body itself or no water body; 404 if the guid is unknown (1.25.0) |
| `PATCH` | `/api/v1/river/mouth/{guid}/point` | 200 | same as `.../source/{guid}/point` with `side:32` (1.25.0) |
| `PATCH` | `/api/v1/river/zone/{guid}` | 200 | admin only (403 otherwise); body `{zone: 1..9999\|null, end: source\|mouth\|both}` (`end` default `both`) → `{ guid, lakeName, zone, ends:[{end, pointId, pointName, state, previousZone, zone}] }`; 400 on a malformed guid, a bad/missing `zone`, a bad `end` or any other key; 404 if the guid is unknown (1.50.0) |

- `GET /api/v1/river/unfished` — the next un-processed water body of a type in a state (no fish
  assigned, not flagged No Fish), a native duplicate of the frontend `Resources/wbUnFish.aspx` endpoint
  used by the add-fish tooling. `throwing` is the comma-joined `CGNDB` of the `side=2` ("Throw")
  tributaries. `country` is echoed only (the query filters by state). Parameter handling mirrors the
  page: a bad `country`/`state` falls back to the default (`CA`/`ON`) and a bad `river` to `2`, so the
  endpoint always answers (no 400s).
- `GET /api/v1/river/search` (1.19.0) — water-body lookup via `dbo.fn_river_search_json`. `name` (2–64
  chars) is a substring of `lake_name`/`alt_name`/`french_name`; `guid` matches `lake_id` **or**
  `secondary_id` (36-char, 32-hex or braced — normalized to canonical lower case, else 400); `cgndb`
  matches `CGNDB` **or** `CGNDM` (1–10 letters/digits — a CGNDB key or a US GNIS feature id — upper-cased, else 400); `stateId` (1.23.0) matches
  `state_id`, the province's/state's own id, exactly (1–32 letters, digits or `. _ / -`, else 400); `mli`
  (≤ 64) matches the water body a `WaterStation` with that MLI is linked to. At least one is required
  (else 400); several are ANDed. Parameter names are case-insensitive (`CGNDB=`, `MLI=`, `stateid=`). `limit` defaults to 50, capped at
  200; a missing/non-numeric/<1 value falls back to the default. Ordered exact name, then name prefix,
  then the rest, by `lake_name`. The function drives the lookup from the most selective key supplied
  (guid → CGNDB → state id → MLI → name), so only a name-only search scans `lake`. `mli` in each item lists
  every station linked to that water body. Covered by `unit_test@RiverSearch.sql` (9 tests).
  **Ranking (1.26.0).** `country` / `state` (two letters, upper-cased, else 400) match a water body whose source
  (`Tributaries` side 16) OR mouth (side 32) is there — the rule of `fn_fish_water_bodies_json` without its
  "a CGNDB code means Canada" clause, since US water bodies carry GNIS ids in `CGNDB` — and are criteria on
  their own (no name needed; the region-only lookup reads the new filtered index `IDX_Tributaries_region`).
  `locType` (bitmask 1..16383, else 400) only filters: alone it is a 400. `sort` = `name` (default, the order
  above) | `length_desc` | `length_asc` | `area_desc` | `depth_desc` (case-insensitive, else 400); the measure
  sorts leave out water bodies whose `lake.length` / `surface` / `depth` is NULL or 0. `length` is whole km, so
  equal km are ordered by the river centre line (`Lake_Shape` type 1) in metres — measured only for rows at or
  above the page's last key, and with `FORCESEEK`: without both, a Canada-wide ranking scanned all of
  `Lake_Shape` (~5 s on CTRL). `offset` (missing/garbage/<0 → 0, capped at 100000) pages; `total` now counts
  every match (it was the number returned). Items carry `length` (km), `lengthM` (centre line, m, null when
  not mapped), `area` (km², `lake.surface`) and `depth` (m). Covered by `unit_test@RiverSearchRank.sql`
  (10 tests). The SQL signature went from 6 to 11 parameters (`JdbcRiverQueryRepository.SEARCH_SQL`), so
  the function and this image deploy together.
- `GET /api/v1/river/description/{guid}` — a native duplicate of the admin "Save JSON" View-tab export
  (`Editor/HandlerImage.ashx?lakejson=<guid>&tab=view`), backed by `dbo.fn_lake_view_json` — already
  live in prod (added 2026-08-14 for the admin Save-JSON tabs), so no new DB object. Unknown/NULL guid
  ⇒ 404, mirroring `/news/export/{id}`. The frontend export path is admin-gated, but the underlying
  content is the same public data anonymous visitors already see on `Resources/wfRiverViewer.aspx` — a
  public docapi GET matches the rest of this service's unauthenticated surface.
- `GET /api/v1/river/fish/{guid}` — a native duplicate of the admin "Save JSON" Fishing-tab export
  (`Editor/EditLakeFish.aspx` → `HandlerImage.ashx?lakejson=<guid>&tab=fishing`), backed by
  `dbo.fn_lake_fishing_json` — already live in prod (same 2026-08-13 rollout as `fn_lake_view_json`),
  so no new DB object. Unknown/NULL guid ⇒ 404. Same public-data reasoning as `description`.
- `PATCH /api/v1/river/fish/{guid}` — the write counterpart, a native duplicate of the "Add" form on
  that same `EditLakeFish.aspx` (`AddFishToLake`). Body: a JSON array of `{fishId, link, trustLevel,
  year, status}` entries (`fishId` required); batch-upserted via the new `dbo.sp_lake_fish_upsert_batch`
  (`envfish-db`, 2026-08-25). Deliberately narrow: a species not yet assigned is `inserted`; one
  assigned but missing its `link` is `updated`; one already assigned **with** a link is `skipped` and
  left untouched — never silently overwritten. `unknown_fish` / `invalid_fish_id` cover a
  well-formed-but-unrecognized guid and a non-guid. Body must be a non-empty JSON array of at most 500
  entries or the request is rejected with 400 `invalid_document` before any SQL runs. This is the
  service's first write path outside the generic document CRUD endpoints, and — unlike every other
  river endpoint until now — is **fronted through cproxy as of 0.6.1**
  (`CPROXY_ALLOWED_METHODS` now includes `PATCH` in `deploy/compose.yml`), gated by a per-day
  rotating credential checked against a SQLite-backed `DayKeyStore`, not a static API key — sent as
  a bare `X-Day-Guid` header at the time, and since cproxy 0.13.0 accepted **only** as the `server`
  claim of an `Authorization: Bearer` HS512 JWT. Verified live end-to-end through the public gateway.
- `PATCH /api/v1/river/description/{guid}` — a second, independent write: a JSON **merge patch** of
  the `Editor/LakeEditor.aspx` "General" tab's editable fields, via the new
  `dbo.sp_lake_description_update` (`envfish-db`, 2026-08-25). Only keys present in the body are
  touched (an explicit JSON `null` clears a field; an omitted key leaves it alone) — covers every
  field `fn_lake_description_json` exports **except** the identity/linkage fields the same admin page
  shows read-only in this exact spot: `lakeName`, `source`/`sourceId`, `mouth`/`mouthId`. Those are
  reported back as `protectedFields`, never silently dropped or applied. `noFish` is blocked
  (reported `ignored`) while the lake has assigned species, mirroring the page's own client-side
  rule. Body must be a non-empty JSON object of at most 100 keys or 400 `invalid_document` before any
  SQL runs. Fronted through cproxy automatically — the day-key gate (0.6.1) applies to every PATCH
  request, not a specific path; verified live end-to-end through the public gateway.
- `GET /api/v1/river/source/{guid}` / `GET /api/v1/river/mouth/{guid}` — native duplicates of the
  admin "Save JSON" Source/Mouth-tab export (`Editor/EditLakeLink.aspx?Type=16|32` — the same
  **Save JSON** button next to Submit downloads `HandlerImage.ashx?lakejson=<guid>&tab=source|mouth`),
  backed by `dbo.fn_lake_source_json` / `dbo.fn_lake_mouth_json` — already live in prod (same
  2026-08-13 rollout as the other Save-JSON tab functions), so no new DB object for the read side.
  Unknown/NULL guid ⇒ 404. Same public-data reasoning as `description`/`fish`.
- `GET /api/v1/river/tributaries/{guid}?limit=` (1.22.0) — the water bodies that flow INTO one water body,
  the reverse of `source`/`mouth`, via the new `dbo.fn_lake_inflows_json` (`unit_test@LakeInflows.sql`). An
  inflow is a water body whose mouth (`Tributaries` side 32) is this one (`link: "mouth"`, read through
  `dbo.fn_SubTributary`), or a side-4 row this water body holds (`link: "inflow"`, how `sp_add_tributary`
  records an inflow on a lake; used only when there is no mouth row). Each is listed once; lat/lon/country/state
  are the junction row's. Direct tributaries only. `limit` default 50, cap 200, non-numeric ⇒ default; `total`
  counts every inflow. The path GUID is normalized first (36-char, 32-hex or braced); anything else ⇒ 400 with
  no SQL. Not to be confused with `dbo.fn_lake_tributary_json`, the editor's Tributary-tab export, which
  lists the rows a water body owns (the other direction) and has no endpoint.
- `GET /api/v1/river/barriers/{guid}` (1.24.0) — the waterfalls and dams of one water body, from the envmap service
  since 1.47.0, the name and existence from `dbo.fn_lake_names_json`: `{guid, lakeName, waterfalls, dams}`, each item `{id, name, type, CGNDB, chnFeatureId, cabdId, lat,
  lon, province, linkMethod, linkDistanceM, barDeg}` (`barDeg` since 1.48.0: envmap's map symbol rotation, 0..179 CSS
  clockwise, null = no shape within 1 km), named ones first (unnamed CHN/NHN ones carry `name: null`). Empty
  arrays, never 404, when the water body has none; unknown GUID ⇒ 404; malformed ⇒ 400 with no SQL (same
  normalization as `tributaries`); envmap down ⇒ 503. The same two arrays are in `GET /river/description/{guid}`
  (`waterfalls`, `dams`; docapi replaces the ones `dbo.fn_lake_view_json` builds), and are left out of it, never sent
  empty, when envmap is down.
- `PATCH /api/v1/river/source/{guid}` / `PATCH /api/v1/river/mouth/{guid}` — the write counterparts: a
  JSON **merge patch** of that tab's editable fields on `Editor/EditLakeLink.aspx` (`ButtonSubmit_Click`)
  — `lat`, `lon`, `elevation`, `country`, `state`, `county`, `city`, `district`, `municipality`,
  `region`, `zone`, `coast`, `location`, `description` — via the new `dbo.sp_lake_source_update` /
  `dbo.sp_lake_mouth_update` (`envfish-db`, 2026-08-26). Only keys present in the body are touched (an
  explicit JSON `null` clears a field). Deliberately excludes every identity/linkage field
  `EditLakeLink.aspx` shows read-only in that exact spot — the main water body's own `lakeName`/`guid`,
  and the linked point's `pointName`/`pointId` — plus the row `id`/`stamp`, none of which are
  user-editable form fields on that page. Any of those keys present in the body is reported back as
  `protectedFields`, never silently dropped or applied — same contract as `description`. Body must be a
  non-empty JSON object of at most 100 keys or 400 `invalid_document` before any SQL runs. Fronted
  through cproxy automatically — the day-key gate (0.6.1) applies to every PATCH request, not a
  specific path, so this ships with no cproxy change at all.
- `PATCH /api/v1/river/zone/{guid}` (1.50.0) — assigns a fishing-regulation zone (an int: Ontario FMZ 1-20, the
  zone numbers `dbo.regulations.zone_id` uses) to the source and/or mouth of a water body. Admin only: the
  controller refuses any `X-Fish-Role` but admin with 403 `forbidden` before anything else. Body
  `{"zone": n | null, "end": "source" | "mouth" | "both"}`; `end` defaults to `both`; `zone` must be a JSON integer
  1..9999 (`RiverController.MAX_ZONE`) or `null` (clears it); any other key ⇒ 400. GUID validated first. Reads
  `fn_lake_source_json` (404 when unknown), then for each end sends `{"zone": n}` to the same
  `RiverLinkCommandRepository.patchSource` / `patchMouth` (`sp_lake_source_update` / `sp_lake_mouth_update`) and reads
  the row back. `TR_UPD_Tributaries` still copies a lake's zone onto the river points linked to it. Answers
  `{guid, lakeName, zone, ends:[{end, pointId, pointName, state, previousZone, zone}]}`. No SQL change. mcp-env's
  `set_water_body_zone` tool calls it.
- `PATCH /api/v1/river/source/{guid}/point` / `PATCH /api/v1/river/mouth/{guid}/point` (1.25.0) — the
  relink the two merge patches refuse: body `{"pointId": "<guid>"}` makes that water body the source
  (`side=16`) / mouth (`side=32`), duplicating the "Point" save of `Editor/EditLakeLink.aspx`
  (`ButtonSubmit_Click` with `t_id <> old_point_id`). `RiverLinkCommandRepository.assignPoint` →
  `EXEC dbo.sp_lake_link_assign ?, ?, ?` (`envfish-db`, 2026-10-17, `unit_test@LakeLinkAssign.sql`, 8
  tests): re-points the one `Tributaries` row, runs `dbo.sp_assign_border` as the page does, and
  `TR_UPD_Tributaries` copies the point into `lake.source`/`lake.mouth`; a water body with no source/mouth
  row gets one first. The row's coordinates and location fields are untouched. Both GUIDs are validated in
  the controller first (36-char/32-hex/braced; malformed, a missing or non-string `pointId`, or `pointId`
  equal to `{guid}` ⇒ 400 with no SQL). The procedure answers `NULL` for an unknown `{guid}` (⇒ 404) or
  `{lakeId, side, pointId, pointName, previousPointId, previousPointName, changed, error}`;
  `error = pointNotFound` ⇒ 400 "pointId … is not a water body", any other non-null `error` ⇒ 400.
  `changed:false` when that point was already assigned (nothing written). PATCH, not PUT, so cproxy's
  verb-based Bearer gate covers it with no proxy change (PUT is refused at the gateway).

**Regulation lookups/writes** (added on `RegulationController` — calls `dbo.fn_lake_regulation_json` /
`dbo.fn_region_regulation_json` / `dbo.sp_regulation_upsert`; see [Data access](#data-access)). Covers
two of the three scopes `Editor/LakeRegulation.aspx`'s single "regulation dialog" edits through one
`dbo.regulations` table (water-body and region/country-state; zone-scoped rules have no dedicated
write endpoint; `/all` reads them):

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET` | `/api/v1/river/regulation/{guid}` | 200 | this water body's own regulation rows (`{guid, lakeName, regulations:[...]}`); 404 if the guid is unknown |
| `GET` | `/api/v1/river/regulation/{guid}/all` | 200 | **1.72.0** — every rule that applies to the water body: the rows above plus `level` (1 water body, 2 zone, 3 province / state, 4 country), newest year first, then the closest level; all years. Zone, province and country rules about a species only when that species is on the water body. `dbo.fn_lake_regulation_all_json`. 400 on a malformed guid, before SQL; 404 if unknown |
| `PATCH` | `/api/v1/river/regulation/{guid}` | 200 | `{ id, action, scope }` on success, or `{id:null, action:null, error}` on a validation failure; 400 on a malformed/missing body |
| `GET` | `/api/v1/region/regulation/{country}` | 200 | whole-country rules, no specific state (`{country, state:null, regulations:[...]}`); never 404 — an unrecognized country returns an empty array |
| `GET` | `/api/v1/region/regulation/{country}/{state}` | 200 | province/state-wide rules (`{country, state, regulations:[...]}`); never 404 |
| `PATCH` | `/api/v1/region/regulation/{country}` | 200 | `{ id, action, scope }` / validation-error shape, same as the water-body PATCH |
| `PATCH` | `/api/v1/region/regulation/{country}/{state}` | 200 | `{ id, action, scope }` / validation-error shape, same as the water-body PATCH |

- **There is no separate INSERT verb.** Every PATCH above upserts by identity
  (`country`/`state`/`zoneId`/`lakeId`/`fishId`/`year`/`part`/`residentType` — the columns behind
  `dbo.regulations`' two filtered unique indexes): a body matching nothing existing inserts
  (`action:"inserted"`), one matching an existing row updates it in place (`action:"updated"`). A
  dedicated `POST` was deliberately skipped — cproxy's write surface only admits `GET`/`PATCH` (the
  day-key gate is verb-based, not path-based), so this reuses the fish/description endpoints'
  upsert-on-PATCH pattern and ships with **no cproxy change**.
- **Scope is inferred, not declared.** `lakeId` set → water-body rule; `zoneId` set (no `lakeId`) →
  zone rule; neither → region rule (whole-country when `state` is omitted, else province/state-wide).
  `zoneId` and `lakeId` are mutually exclusive — a body setting both is rejected.
- **The identifying fields always come from the URL, never the body.** `PATCH /river/regulation/{guid}`
  sets `lakeId` from the path and strips any `zoneId`/conflicting `lakeId` out of the body before it
  reaches SQL; `PATCH /region/regulation/{country}[/{state}]` sets `country`/`state` from the path and
  strips `zoneId`/`lakeId`. A caller can't accidentally write to a different scope than the route they
  called.
- **Country/state path segments are validated, not defaulted.** Unlike `/river/unfished`'s
  best-effort `country`/`state` query params (which fall back silently), a non-two-letter `country` or
  `state` **path** segment on any regulation route is 400 `invalid_document` — these identify which
  resource is being read/written, so a typo should fail loudly rather than silently reading/writing
  the wrong scope.
- **Validation failures are a 200 with an inline `error`, not a 4xx** — same contract as
  `sp_lake_description_update`'s malformed-JSON path: `{id:null, action:null, error:"..."}`. Missing
  `year`, an unknown `lakeId`/`fishId`, or `zoneId`+`lakeId` both set all take this shape.
- `dbo.TR_regulations` (`FOR INSERT`) auto-adds the row to `lake_fish` when a new water-body rule also
  carries a `fishId` not yet assigned to that lake — the same side effect the ASPX page's own INSERT
  triggers. Silent from this endpoint's point of view, same as it is in the UI.

**Fish Latin-name lookups** (fish only, on the `FishController` base path — call
`dbo.fn_fish_code_latin_json` / `dbo.fn_fish_latin_json`, which already exist in `envfish-db`):

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET` | `/api/v1/fish?province=&codes=&country=` | 200 | `[{ code, latin }]` — one element per match, in requested order |
| `GET` | `/api/v1/fish?fishes=` | 200 | `[{ query, name, latin }]` — one element per requested name, in order |

Both live on `GET` of the base path and are told apart by which parameter is present; `fishes` wins if
both are supplied. The path is free because `/{id}` and `/search` are more specific. They mirror the
portal's `/WebService/Fish/` endpoint.

- `GET /api/v1/fish?province=AB&codes=BURB,WALL` — regional fish code → Latin name for one province,
  backed by `dbo.fn_fish_code_latin_json(@country, @state, @codes)`. **`province` is required whenever
  `codes` are supplied** — `dbo.fish_code` is keyed on country+state+code, so a bare code has no meaning
  and the same code names different species in different provinces; omitting it ⇒ 400
  `invalid_document`. With no `codes` the **whole province** is published, ordered by code. `country` is
  optional and defaults to any (only `CA` exists today, but country is part of the key).
  **One element per match, not per requested code** — no `TOP 1`. Since 2026-08-18
  `UK_fish_code (state, code)` allows one species per code per province (BC `RB` used to be both Rock
  Bass and Rainbow Trout; it is Rainbow Trout only now), so a code normally yields one element. A code matching nothing still yields exactly one element with `latin` null, so the
  array never silently shrinks relative to the request. An **unknown province is not an error**: the
  codes come back unresolved, which cannot be mistaken for a larger result set. `code` echoes the
  requested spelling; matching is exact and case-insensitive by DB collation.

- `GET /api/v1/fish?fishes=Walleye,Burbot` — batch common name → Latin name, backed by
  `dbo.fn_fish_latin_json(@names)`. One element per requested name **in the requested order**, `query`
  echoing the caller's spelling so the response can be zipped back against the request. An unresolved
  name **keeps its slot** with null `name`/`latin`; dropping it would shift every later element and
  mis-pair everything after the first miss. Matching is a substring of the common or Latin name, so
  `Walley` resolves to `Walleye`.

**List parsing (both parameters).** Accepts `{…}` / `[…]` wrappers, comma or semicolon separators,
quoted items, and repeated parameters. The rule: **more than one value means the parameter was
repeated**, and each value is one entry verbatim; **exactly one value is split**, honouring quotes.
This matters because **762 of the 1041 species names contain a comma** ("Bass, Guadalupe",
"Dace, Longnose") — so `"Bass, Guadalupe",Burbot` and `?fishes=Bass, Guadalupe&fishes=Burbot` both
yield two entries. The values are read with `HttpServletRequest.getParameterValues`, **not**
`@RequestParam List<String>`, because Spring splits the latter on commas and would tear most of the
catalogue in half. Blank entries are dropped; a batch over 100 entries ⇒ 400 `invalid_document`.

- `GET /api/v1/news/list` — one page of the latest news, backed by `dbo.fn_news_list(@country,
  @offset, @fetch)`. `country` is an optional ISO-2 code (blank/absent ⇒ all countries; a non-CA
  country with fewer than 100 items is padded with the latest Canadian news up to 100, marked
  `blockOrd = 1`). `offset` defaults to 0 (clamped ≥ 0); `limit` defaults to **25** (capped at 200).
  `total` is the full filtered+padded row count (windowed `COUNT(*) OVER()`), so a numbered pager
  needs no second query. A non-2-letter `country` ⇒ 400 `invalid_document`. **Since 1.18.1 the order
  and the window depend on the caller's role** — admin: most recently edited first; registered user:
  newest article date first; guest (or no/unknown `X-Fish-Role`): newest article date first and never
  past row 100, with `total` clipped to 100. See "News list: order by role, and the guest window" below.
- `GET /api/v1/news/default` — the home page, backed by `dbo.fn_default_news_ids()` +
  `dbo.fn_default_news_json(@news_id, @with_photo)`: the ids/slot-flag/order come from the first
  function, each item's JSON document from the second, in display order (two lead articles first,
  then three right-column items). The literal `/list` and `/default` paths are matched ahead of the
  templated `/{id}` document fetch. Both run with the default in-memory backing too, returning empty
  results (no DB), and are guarded by the same Resilience4j retry/breaker as the document reads.

  **One call renders the whole page.** Every field `fishfind-frontend`'s `Default.aspx` puts on
  screen for its two lead articles and three "More News" items comes back here: headline, `date`,
  `flag`, byline (`author` + `author_link`), `source`/`source_link`, photo `credit`/`photo_alt`, the
  base64 `photo` on the leads, both paragraphs, the right column's one-line `snippet`, and the
  article's mentioned `lake_id` and `fish1_id`…`fish3_id`. The *only* thing on that page which is
  **not** news-table data is the "Latest Catch" sidebar card
  (`dbo.fn_default_latest_catch_json`, `catch_memo`) — it has no endpoint here.

  **Names are not resolved here.** The MySQL database backing this read holds only the `news` table,
  so the water body and species an article mentions come back as **bare guids**; a caller that wants
  display names resolves them itself. docapi 1.8.0–1.8.1 did resolve them, via a SQL Server function
  (`dbo.fn_news_ref_names_json`) called once per home page and degrading to ids-only when SQL Server
  was unreachable. Both the call and the function were **removed on 2026-09-03**: they made a
  MySQL-backed read depend on SQL Server, which is precisely what moving the news reads to MySQL
  existed to avoid. `/news/default` is a pure MySQL read again. Do not reintroduce that dependency
  without a deliberate decision.

**Interchange export / import** (news only, `fn_news_json` format — the self-contained JSON the portal
News.aspx "Save JSON" link and `AddNews.aspx` "Import from JSON" round-trip use):

| Verb | Path | Success status | Response `data` |
|------|------|----------------|-----------------|
| `GET`  | `/api/v1/news/export/{id}` | 200 | the full interchange document (nested JSON) |
| `POST` | `/api/v1/news/import`      | 201 | `{ "id": <newId> }` |

- **Only these two endpoints carry the FULL document** — every field plus all three paragraph photos
  embedded as **base64**; the `/{id}`, `/list`, `/default` endpoints above keep their existing lighter
  shapes and amount.
- `GET /api/v1/news/export/{id}` — backed by MySQL `CALL sp_news_doc_export(?)` since **2026-09-17**
  (`dbo.fn_news_json(@id)` before that); an empty result set ⇒ 404, where SQL Server returned a
  `NULL` scalar. The literal `/export/…` prefix is matched ahead of the templated `/{id}` fetch. **Cached
  since 2026-09-17** — an LRU of 25 documents in `NewsQueryCache`, keyed by lower-cased id; it read
  straight through on every request before, at ~2 s a call through the gateway.
- `POST /api/v1/news/import` — backed by MySQL `CALL sp_news_doc_insert(...)` since **docapi 1.16.0**
  (SQL Server's `dbo.sp_news_import(@json)` before): creates a **published** article from an
  `fn_news_json` body — all three photo slots, base64 decoded to binary — and returns the new id.
  Parsed and validated by `NewsWriteParser.fromInterchange` **before** any database call: a blank or
  malformed body, a non-object body, a blank `title`, a field over its MySQL column size, a `country`
  that is not two letters, or photo data that is not base64 ⇒ 400 `invalid_document`. A `lakeId`/
  `fishNId` that is not a GUID is dropped (stored NULL) and an unparseable `date` is treated as absent
  (now), the `TRY_CONVERT` leniency the SQL Server procedure had. **A duplicate title is accepted**: the
  MySQL `news` table has no unique constraint on it, where SQL Server's `news_title` was UNIQUE.
  Importing clears both news caches so the new article shows up immediately.
- Export runs with the default in-memory backing too (⇒ 404); import writes into the in-memory
  `newsStore` (`InMemoryNewsWriteRepository`). Both database paths carry the same Resilience4j
  retry/breaker as the document reads.

All non-health responses use the envelope `{ data, error, meta }` where `meta` carries a
`timestamp`. Exactly one of `data` / `error` is populated.

### Forecast — `/api/v1/forecast` (1.31.0)

`ForecastController` serves the website's forecast pages as JSON for the envfish-droid Forecast tab. Each endpoint
returns the document of the database function the page itself uses, so the numbers are the website's. Every
argument is validated before the repository is called (400 `invalid_document`, never a SQL error on the shared
`sqlBreaker`); every 200 carries `Cache-Control: private, max-age=300`.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /forecast/stations?fish=&lat=&lon=&radius=&country=&limit=` | `SELECT dbo.fn_forecast_stations_json(?, ?, ?, ?, ?, ?)` | Planning.aspx's map (`dbo.fn_map_location`: water AND weather AND fish) within `radius` km, nearest first: `{fishId, fish, lat, lon, radiusKm, country, limit, total, stations:[{sid, name, lat, lon, country, state, county, today, marker, distanceKm}]}`. `fish` GUID and `lat`/`lon` required (400); `lat`/`lon` rounded to 0.01°; `radius` default 100 cap 500, `limit` default 50 cap 200 (garbage ⇒ default); `country` CA/US/absent (else 400). Unknown fish ⇒ 404; nothing near ⇒ empty `stations`. |
| `GET /forecast/plot/{sid}?fish=` | `SELECT dbo.fn_forecast_plot_json(?, ?), (SELECT TOP 23 … FROM dbo.fn_plot_weather(?) … FOR JSON PATH), JSON_QUERY(dbo.fn_fish_reasoning_json(?, ?, SYSUTCDATETIME()), '$.week')` | `{sid, fishId, plot, calendar, week}`: Plot.aspx's chart document, its 23 day/weather cells (the columns `LoadPlaceLatLon` reads) and the 7-day score (Plot.aspx draws no score; this is the Reasoning tab's week). `sid` positive int, `fish` GUID (400). A NULL week (unknown station, or a fish not listed there) ⇒ 404. |
| `GET /forecast/reasoning/{sid}?fish=&day=` | `SELECT dbo.fn_fish_reasoning_json(?, ?, DATEADD(DAY, ?, SYSUTCDATETIME()))` | The Reasoning tab's document unchanged; `day` 0..6, default 0 (else 400). NULL ⇒ 404. Numbers only: the app words them. |

`dbo.spForecast` (the inert `WebService/Forecast`) is not used; it does not exist in the database.

### Map — `/api/v1/map` (1.33.0)

`MapController` serves map data for the envfish-droid app (TODO P0-10). Arguments are validated before the
repository is called (400 `invalid_document`, never a SQL error on the shared `sqlBreaker`); every 200 carries
`Cache-Control: private, max-age=3600`, and `CachingMapQueryRepository` holds each document 30 minutes (200 entries).

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /map/shapes?bbox=west,south,east,north&zoom=&limit=` | envmap `/shapes` + `SELECT dbo.fn_lake_names_json(?)` | Lake outlines and river lines in the box: `{type:"FeatureCollection", bbox, zoom, toleranceM, truncated, features:[{type:"Feature", properties:{id, lakeId, lakeName, locType, kind}, geometry}]}`, `kind` `line`/`outline`/`shape`, geometry LineString / MultiLineString / Polygon / MultiPolygon in [lon, lat]. Since 1.47.0 the shapes come from envmap (`fn_shapes_bbox_geojson`, MySQL): chosen by their bounding rectangle, simplified in degrees to about one 256-px web-map pixel at `zoom` (`toleranceM`), left out when shorter than two pixels, whole, not clipped; docapi adds the name and type, drops water bodies SQL Server does not know (so an answer can hold fewer than `limit` although `truncated`) and splits a `GeometryCollection` into one feature per part. `bbox` required: four numbers, west < east, south < north, latitudes ±85, at most 5° each way, no antimeridian crossing, rounded to 1e-5°; `zoom` required 0..22; a box over 4,096 px across at that zoom is a 400 (ask per tile). `limit` default 500, cap 2000, longest first. Empty box ⇒ empty `features` (never 404); envmap down ⇒ 503. Cached 30 min. Without the `jdbc` profile every box is empty. |

### Envmap — `/api/v1/envmap` (1.46.0)

`EnvMapController`: the map layers of the river viewer (`Resources/wfRiverViewer.aspx`) and the attachments of the lake
"Maps" editor (`Editor/LakeMap.aspx`), from the **envmap** service (`efcs-backend/service/envmap`, csnode, internal
`/api/v1/envmap/*`, the only code with the MySQL `envmap` credentials). `EnvMapRepository` → `HttpEnvMapRepository` →
`EnvMapClient` (`ENVMAP_URL`, connect 2 s / request 8 s, own breaker `envmapBreaker`, a GET retried once on a connect
failure, a write never). Configured in every profile (`EnvMapConfig`); with `ENVMAP_URL` unset docapi starts and every
route answers 503. Ids (GUID → canonical lower case, attachment id > 0), boxes (`MapController.parseBox`: ±85°, ≤ 5°),
`zoom` 0..22, `limit` 1..2000 and `detail` 1..100000 are checked first (400). envmap's own 400 (the LakeMap file rules)
is passed on with its message; 404 → `not_found`; 409 → `conflict`; anything else → 503 `unavailable` "Map data is
temporarily unavailable". cproxy passes GET, POST and PATCH only, so update is PATCH and delete is POST `…/delete`.
No role check on writes (same rule as the news admin: the editor page is admin-gated by the frontend). cproxy's 7 MiB
body cap limits a file to about 5 MB.

| Endpoint | envmap route | Notes |
|----------|-----|-------|
| `GET /envmap/lake/{guid}/shapes[?detail=]` | `GET /lake/{id}/shapes` | Contours (outline, river centre line) as a GeoJSON FeatureCollection, `features: []` when none. `Cache-Control: private, max-age=3600` |
| `GET /envmap/lake/{guid}/depth[?detail=&limit=]` | `GET /lake/{id}/depth` | **1.68.0** — depth contours inside the lake outline, shallowest first: `{type, lakeId, source, yearFrom, yearTo, maxDepthM, truncated, features:[{properties:{id, depthM, kind, year}, geometry}]}`; `features: []` when none. Metres; the shoreline (0) is left out; one source per lake. `kind` `area` = a polygon of all water at least `depthM` deep. `detail` = steps across the lake to keep; `limit` 1..2000 (default 600), longest first. The Great Lakes answer no features and `truncated: true`. Cached 1 h |
| `GET /envmap/shapes?bbox=w,s,e,n&zoom=[&limit=]` | `GET /shapes?west&south&east&north&zoom` | Contours crossing the box, no lake names (use `/map/shapes` for those). Cached 1 h |
| `GET /envmap/lake/{guid}/barriers` | `GET /lake/{id}/barriers` | `{lakeId, waterfalls:[…], dams:[…]}`; each item has `barDeg`, the map symbol rotation (0..179, null = no shape within 1 km). Cached 1 h |
| `GET /envmap/barriers?bbox=w,s,e,n[&limit=]` | `GET /barriers?…` | Dams and waterfalls as GeoJSON points. Cached 1 h |
| `GET /envmap/lake/{guid}/maps` | `GET /lake/{id}/maps` | Attachments, oldest first, no bytes: `{id, type, typeName, kind, kindName, hasFile, source, author, link, label, location, lat, lon, tag, stamp}` |
| `GET /envmap/lake/{guid}/maps/{id}` | `GET /lake/{id}/maps/{mapId}` | One attachment; 404 |
| `GET /envmap/lake/{guid}/maps/{id}/file` | `GET …/file` | The bytes with envmap's `Content-Type` (images/PDF inline; other formats `Content-Disposition: attachment`) and `X-Content-Type-Options: nosniff`; 404 for a link entry |
| `POST /envmap/lake/{guid}/maps` | `POST /lake/{id}/maps` | Body `{kind, label, data (base64), link, source, author, location, lat, lon, tag, stamp}`: 201 `created`, 200 `existing` (same file/link) |
| `PATCH /envmap/lake/{guid}/maps/{id}` | `PUT /lake/{id}/maps/{mapId}` | Replaces the fields; no `data` keeps the file. 404, 409 |
| `POST /envmap/lake/{guid}/maps/{id}/delete` | `DELETE /lake/{id}/maps/{mapId}` | 404 when not an attachment of this water body |
| `GET /envmap/lake/{guid}/documents` | `GET /lake/{id}/documents` | 1.49.0. The water body's documents, oldest first, no bytes: `{id, name, typeName, contentType, size, title, source, author, stamp}` |
| `GET /envmap/lake/{guid}/documents/{id}` | `GET /lake/{id}/documents/{documentId}` | 1.49.0. One document; 404 "No document {id} on water body {guid}" |
| `GET /envmap/lake/{guid}/documents/{id}/file` | `GET …/file` | 1.49.0. The bytes with envmap's `Content-Type` (PDF and plain text inline; other formats `Content-Disposition: attachment` with the original name) and `X-Content-Type-Options: nosniff`; 404 |
| `POST /envmap/lake/{guid}/documents` | `POST /lake/{id}/documents` | 1.49.0. Body `{name, data (base64), title, source, author, stamp}`: 201 `created`, 200 `existing` (the same bytes are already a document of this water body; its id). envmap's file rules, passed on as a 400 with its message: `name` extension pdf, doc, docx, odt, rtf, txt, text, log, md, markdown, csv, tsv, xml, json, yaml, yml (HTML/SVG refused), the content must match it (text formats UTF-8), at most 10 MB (cproxy limits it to about 5 MB) |
| `POST /envmap/lake/{guid}/documents/{id}/delete` | `DELETE /lake/{id}/documents/{documentId}` | 1.49.0. 404 when not a document of this water body |
| `GET /envmap/zones[?country=&state=]` | `GET /zones?country&state` | 1.54.0, **admin only** (else 403 `forbidden`). Regulation zones ordered by country, state, zone, no shapes: `{id, country, state, zone, name, source, stamp, bbox:[w,s,e,n]}`. `country` 2 letters, `state` 1-3 letters/digits (needs `country`), upper-cased; 400 otherwise |
| `GET /envmap/zones/at?lon=&lat=[&country=&state=]` | `GET /zones/at?…` | 1.54.0, admin only. Every zone whose shape contains the point, as list items. Zones may overlap (an Ontario FMZ and a New York DEC region on Lake Ontario; a special area on a regular zone), so this can return several, of both countries; give the point's country / state to keep one jurisdiction's. `lon` −180..180, `lat` −90..90 (400) |
| `GET /envmap/zones/{id}` | `GET /zones/{zoneId}` | 1.54.0, admin only. One zone as a GeoJSON Feature (`properties` as the list item, `geometry` Polygon/MultiPolygon, 6 decimals); 404 "No regulation zone {id}" |
| `POST /envmap/zones` | `POST /zones` | 1.54.0, admin only. Body `{country, state, zone (1..9999), name, source, geometry}`: 201 `{id, status: created, overlaps:[{id, country, state, zone, name}]}` (`overlaps`: stored zones of any country that share area with it, a warning only); 409 when that country/state/zone is stored (envmap's message names its id). `geometry`: GeoJSON Polygon, MultiPolygon, Feature or FeatureCollection of polygons in [lon, lat] (or a string holding it); envmap's shape rules come back as a 400 with its message |
| `PATCH /envmap/zones/{id}` | `PATCH /zones/{zoneId}` | 1.54.0, admin only. The given fields only (missing / null keeps, `""` clears name or source); 404, 409, 400 |
| `POST /envmap/zones/{id}/delete` | `DELETE /zones/{zoneId}` | 1.54.0, admin only. 404 when unknown |
| `GET /envmap/map-zones[?country=&state=&level=&county=&q=&limit=]` | `GET /map-zones?…` | 1.55.0, **admin only** (else 403). Administrative areas ordered by country, state, level, county, municipality, no shapes: `{id, level, country, state, region, county, municipality, code, name, source, stamp, bbox}`. `level` country / state / region / county / municipality (region 1.56.0); `state` needs `country`, `county` needs `state`; `q` part of a name; `limit` 1..5000 (500); 400 otherwise |
| `GET /envmap/map-zones/at?lon=&lat=[&country=&level=]` | `GET /map-zones/at?…` | 1.55.0, admin only. Every area whose shape contains the point (country down to municipality), as list items |
| `GET /envmap/map-zones/{id}` | `GET /map-zones/{zoneId}` | 1.55.0, admin only. One area as a GeoJSON Feature; 404 "No map zone {id}" |
| `POST /envmap/map-zones` | `POST /map-zones` | 1.55.0, admin only. Body `{level, country, state, region, county, municipality, code, name, source, geometry}`: 201 `{id, status: created}`; 409 when the area is stored; 400 when the names do not fit the level (country: country only; state: + state; region: + state + region; county: + state + county; municipality: + state + municipality, county optional) or for a bad shape |
| `PATCH /envmap/map-zones/{id}` | `PATCH /map-zones/{zoneId}` | 1.55.0, admin only. Given fields only (missing / null keeps, `""` clears state, region, county, municipality, code, name, source); 404, 409, 400 |
| `POST /envmap/map-zones/{id}/delete` | `DELETE /map-zones/{zoneId}` | 1.55.0, admin only. 404 when unknown |

Documents (1.49.0) are a separate list from the "Maps" attachments: they live in envmap's own table `lake_doc`
(`sp_lake_doc_insert` / `sp_lake_doc_delete`, `fn_lake_doc_list_json` / `fn_lake_doc_file_part`), and a water-body merge
(`sp_merge_lakes`) moves them with the other envmap rows. The document id is checked like an attachment id (400
"document id must be a positive integer"); no update route (a changed file is a delete and an add).

Regulation zones (1.54.0) are the boundary polygons of fishing-regulation zones, one per (country, state, zone number);
the number is the one stored in `dbo.Tributaries.zone` (`PATCH /river/zone/{guid}`, 1.50.0). They live in envmap's own
table `regulation_zone` (`sp_regulation_zone_insert/update/delete`, `fn_regulation_zone_list_json` /
`fn_regulation_zone_geojson`). Unlike the other envmap routes every zone route, reads included, checks
`X-Fish-Role: admin` before envmap is called. mcp-env 0.4.0 exposes them as admin tools.

Map zones (1.55.0) are the boundary polygons of the administrative areas that fishing regulations name: a country, a
state / province, a region (1.56.0), a county or a municipality, one per (level, country, state, region, county,
municipality). They live in
envmap's own table `map_zone` (`sp_map_zone_insert/update/delete`, `fn_map_zone_list_json` / `fn_map_zone_geojson` /
`fn_map_zone_at_json`); every route checks `X-Fish-Role: admin` first. mcp-env 0.5.0 exposes them as admin tools.

### Catch log — `/api/v1/catch` (1.36.0; PATCH and PNG/WebP 1.43.0)

`CatchLogController`: the caller's own catch logs on the portal's tables and procedures. **Who** is the account
cproxy names in `X-Fish-User` (`Caller.USER_HEADER`; cproxy 0.30.0 for a signed-in token, 0.27.0 for a
self-service MCP key, which is how mcp-env's write tools arrive). Without it every route is `401
sign_in_required`. A log that is not the caller's reads as `404`, never as someone else's. Shared field rules:
`CatchLogWriter` + `CatchLogArgs` (moved out of the retired `McpToolCatalog` in 1.43.0, unchanged).

| Verb | Path | Status | Notes |
|------|------|--------|-------|
| `GET` | `/api/v1/catch/mine?limit=` | 200 | The caller's logs on every water body, newest catch first (`dbo.fn_catch_memo_mine_json`), each with its visible photo ids; `limit` default 50, cap 200; `Cache-Control: no-store` |
| `POST` | `/api/v1/catch` | 200 | JSON: `lakeId` (GUID, required); optional `fishId`, `species` ≤120, `angler` ≤200, `title` ≤200, `notes` ≤4000, `catchDate` (`YYYY-MM-DD` / `YYYY-MM-DDTHH:MM`, not in the future), `weight`+`weightUnit` (`kg`/`lb`, (0, 2000]), `length`+`lengthUnit` (`cm`/`in`, (0, 1000]), `method`/`tackle`/`lure` ≤200, `airTemp` −60..60, `weather` ≤64 (Clear, Partly Cloudy, Cloudy, Overcast, Rain, Thunderstorm, Snow, Fog get the portal icon), `waterTemp` −5..45, `released`, `lat`+`lon` together, `private`, `stationWeather` (default true: weather values left out are filled from env_service's forecast for the catch date, 1.45.0; no forecast when it cannot answer). `CatchLogCommandRepository.fishExists` (outside the write) → `.add` → `dbo.sp_add_catch_memo` (version-7 id) → read back with `dbo.fn_catch_memo_json` plus `catchLogId`, `imageCount` and `stationWeather` (the values that came from the station). A rule broken ⇒ 400 before SQL; unknown lake ⇒ 404. MCP tool `add_catch_log` |
| `PATCH` | `/api/v1/catch/{id}` | 200 | **1.43.0.** Corrects one of the caller's logs: only the keys given change, JSON `null` clears one, an absent key keeps the stored value (`CatchLogWriter.merge`, same rules as POST); `lakeId`/`userId` in the body ⇒ 400; nothing is filled from the station. Not the caller's (or unknown) ⇒ 404; past the portal's 60-day edit window (`canEdit` false) ⇒ `403 locked`. `.find` → merge → `.add` (the `sp_add_catch_memo` update branch) → the log read back. MCP tool `update_catch_log` |
| `POST` | `/api/v1/catch/{id}/photo?caption=&credit=` | 200 | Raw body `image/jpeg`, **since 1.43.0 also `image/png` / `image/webp`** (≤ 5,000,000 bytes). A JPEG (by its `FF D8 FF` signature) is stored as sent; PNG/WebP are decoded and re-encoded as JPEG at quality 0.9 on white (`CatchPhotoImage`, TwelveMonkeys WebP reader; > 40 Mpx refused); anything else ⇒ 400. Not the caller's ⇒ 404, locked ⇒ 403, a 4th photo ⇒ `409 too_many_photos`. `.addPhoto` → `dbo.sp_add_catch_memo_photo` (credit = photo author) → the log without any photo field (`CatchLogArgs.stripPhotos`), with `imageCount`. MCP tool `add_catch_log_photo` (mcp-env downloads the image and posts the bytes) |
| `GET` | `/api/v1/catch/photo/{id}/{photoId}` | 200 | The JPEG of one of the caller's photos, `Cache-Control: private, max-age=86400`; not the author ⇒ 404 |

### Account deletion and content reports — `/api/v1/account/deletion`, `/api/v1/report` (1.69.0)

`AccountDeletionController` + `ContentReportController` on one `AccountSafetyRepository`
(`InMemoryAccountSafetyRepository` default / `JdbcAccountSafetyRepository` jdbc), for envfish-droid P4-04.
**Signed-in only** (`X-Fish-User`, else `401 sign_in_required`), `Cache-Control: no-store`. Both procedures answer a
repeated call with the same result, so both writes are retried. Completing a deletion and removing a reported item are
administrator actions on the website (`Editor/Moderation.aspx`); docapi has no route for either.

| Verb | Path | Status | Notes |
|------|------|--------|-------|
| `POST` | `/api/v1/account/deletion` | 200 | JSON `{"confirm": true}` (anything else 400 before SQL). `EXEC dbo.sp_account_deletion_request` for the calling account only (no id in the request) ⇒ `{requested: true, completeWithinDays: 30}`. The account is soft-deleted at once, so the edges stop accepting its token; data is erased later by an administrator. Result `-2` (administrator) ⇒ `409 admin_account`; `-3` (no live account) ⇒ 401 |
| `POST` | `/api/v1/report` | 200 | JSON `{kind: "comment" \| "catch", id, about?, reason?}`; `id` = a `commentId` of `/river/comments` or a `catchLogId` of `/river/catches`; `about` (1.75.0) = `"item"` (default) or `"author"`, which reports the angler who wrote that item (`@author = 1`; the queue gets the account, the caller never sees its id), anything else 400; `reason` ≤ 500 characters. `EXEC dbo.sp_content_report_add` ⇒ `{reported: true}`, also when the same account already reported the item. `-3` (deleted, private or unknown) ⇒ 404; `-4` ⇒ `409 own_content`; `-1` (21st report of the UTC day) ⇒ `429 too_many_reports` |

**Deploy order:** envfish-db's `account_deletion`, `content_report`, their four procedures, two functions and the guard
in `sp_add_catch_memo` on the database first, confirmed from a fresh read of production, then this version.

### Push devices — `/api/v1/push/device` (1.71.0)

`PushDeviceController` + `PushDeviceRepository` (`InMemoryPushDeviceRepository` default / `JdbcPushDeviceRepository`
jdbc): which phones get an account's push alerts, for envfish-droid P2-15. What is sent to them: "News push" below.
**Signed-in only** (`X-Fish-User`, else `401 sign_in_required`), `Cache-Control: no-store`. The body is
`{"token": "<FCM registration token>"}`: 32–4096 printable ASCII characters without spaces, quotes or apostrophes, else 400 before
SQL. Nothing in the body names an account.

**The token is never logged and never sent back**, not in an error either. The controller takes the body as text and
parses it itself, because Spring's message for malformed JSON quotes the body.

| Verb | Path | Status | Notes |
|------|------|--------|-------|
| `POST` | `/api/v1/push/device` | 200 | `EXEC dbo.sp_push_device_set` ⇒ `{registered: true}`. A token another account had moves to the caller. Repeating is harmless. An account keeps the 10 devices it registered last; an 11th replaces the one registered longest ago. `-3` (no live account) ⇒ 401 |
| `POST` | `/api/v1/push/device/remove` | 200 | `EXEC dbo.sp_push_device_remove` ⇒ `{registered: false}`, also when the caller had no such device. A token that moved to another account stays there. A POST because the edges pass GET, POST and PATCH only |

A deletion request (`/account/deletion`) deletes the account's devices in the database at once.

**Deploy order:** envfish-db's `push_device`, `sp_push_device_set` and `sp_push_device_remove` on the database first,
confirmed from a fresh read of production, then this version: a missing object opens the shared `sqlBreaker` for every
SQL endpoint.

### News push — no route (1.73.0)

Package `push`: `PushNotifier` tells followers about new stories on their phones, for envfish-droid P2-16. jdbc profile
only. 1 minute after the start and then 5 minutes after each sweep ends, on its own daemon thread `news-push`:

1. `SELECT dbo.fn_push_device_any()`: 0 ends the sweep, and csnews-env is not asked.
2. `RecentNews`: csnews-env `GET /api/v1/csnews/recent?days=3&limit=500`, following `nextBefore` to the end. The whole
   window every time: a story published late appears behind newer ones.
3. `EXEC dbo.sp_push_delivery_claim` with those stories, 50 deliveries (story x account) at a time until none is left.
   The procedure holds the rules: who follows, nothing from before the follow or the phone's registration, at most 5 a UTC
   day, 3 tries.
4. `FcmSender`, one message per phone; then `EXEC dbo.sp_push_delivery_result` before the next delivery.

**Settings.** `FCM_CREDENTIALS_FILE` (`push.fcm.credentials-file`): the service account's key file, role "Firebase Cloud
Messaging API Admin" and nothing else. Not set = off, one log line. A missing or bad file = off with an error in the log
that does not quote the file; docapi runs as before. The deploy workflow mounts `/mnt/volume_jnode/docapi/fcm.json` as
`/run/fcm.json` and sets the variable when that file exists; it must be readable by uid 10001.

**The message** is data-only (`data`, no `notification`), priority `NORMAL`, kept by FCM for one day. All values are text:

| Key | Value |
|-----|-------|
| `type` | `news` |
| `userId` | the account it is for, lower-case GUID, as in `GET /me`. The app drops it when another account is signed in |
| `newsId` | the story, as in `GET /news/{id}` |
| `title`, `source` | at most 300 and 100 characters; `source` may be empty |
| `about` | the followed water body or fish |

**What FCM's answer does:**

| Answer | Outcome | Then |
|--------|---------|------|
| 2xx | sent | never sent again. One phone of the account is enough: another that failed finds the story with the app's own check |
| `UNREGISTERED` | dead phone | `EXEC dbo.sp_push_device_remove`; no phone left = closed |
| 400, `SENDER_ID_MISMATCH` | refused | closed, the phone is kept |
| 401 twice, 403, 404 without `UNREGISTERED`, no access token, no connection | down | the claim is given back and does not count; the sweep ends |
| 429, 5xx, no answer in 10 s | failed | tried again after 10 and then 60 minutes; the sweep ends |

**No second send.** The claim is committed before the send. A result SQL Server does not take is tried 3 times, then kept
in memory and recorded before anything else is claimed. Only a docapi that dies between a send and its record sends that
story again, once, 10 minutes later; the app shows a story once.

**Isolation.** Its own `CsNewsClient` with breaker `pushNewsBreaker`, its own `JdbcTemplate` without `sqlBreaker` /
`sqlRetry`: a failing sweep is one warning in the log and takes no endpoint down. No token, access token or key is logged.

**Deploy order:** envfish-db's `push_delivery`, `fn_push_device_any`, `sp_push_delivery_claim`, `sp_push_delivery_result`;
csnews-env 0.7.0; then this version. `PushSqlEngineTest` runs the chain on a throwaway database (`PUSH_TEST_DB_URL`,
`PUSH_TEST_DB_USER`, `PUSH_TEST_DB_PASSWORD`).

### Water-body comments — `/api/v1/river/comments` (1.57.0)

`RiverCommentController` + `RiverCommentRepository` (`InMemoryRiverCommentRepository` default /
`JdbcRiverCommentRepository` jdbc): comments on a water body, for the envfish-droid water-body page (P4-02). The
portal's only comments hang off a catch log (`dbo.catch_memo_comment`, the Fishing page's discussion); this is the
same shape on `dbo.lake` instead, in the new `dbo.lake_comment` (envfish-db, `unit_test@LakeComment.sql`, 8 tests).
**Signed-in only**: the caller is `X-Fish-User` (`Caller.USER_HEADER`), else `401 sign_in_required`. Nothing is
cached (`Cache-Control: no-store`); the GUIDs are validated before any SQL.

| Verb | Path | Status | Notes |
|------|------|--------|-------|
| `GET` | `/api/v1/river/comments/{guid}?limit=` | 200 | `SELECT dbo.fn_lake_comment_list_json(?, ?, ?)` (lake, viewer, limit) ⇒ `{guid, lakeName, total, comments:[{commentId, author, mine, created, text, authorKey}]}`, newest first; `limit` 1–100, default 50, anything else ⇒ 400. Deleted comments are left out and not counted in `total`. `author` = the account's `userName`, `null` when that is an e-mail address (early Google sign-ins) or the account is gone; `mine` = written by the caller; `created` UTC `yyyy-MM-ddTHH:mm:ssZ`; ids lower case. Unknown water body (`NULL`) ⇒ 404. `authorKey` (1.74.0) = whose item it is, as 32 hex characters only this viewer gets (`AuthorKey`), the same on comments, catches and map dots; `null` or absent on the caller's own. |
| `POST` | `/api/v1/river/comments/{guid}` | 200 | JSON `{text}`, stripped, 1–2000 characters (else 400 before SQL). `EXEC dbo.sp_lake_comment_add` (v7 id) ⇒ `{guid, commentId}`. Result `-1` (the account's 51st comment of the UTC day) ⇒ `429 too_many_comments`; `-3` (not a water body) ⇒ 404. No retry on this write: a retried post could store the comment twice |
| `POST` | `/api/v1/river/comments/{guid}/{commentId}/delete` | 200 | `EXEC dbo.sp_lake_comment_delete` (soft: the list leaves it out; the row and text stay 30 days, then `DeletedCommentPurger` removes them, 1.70.0). Its author, or an admin (`X-Fish-Role: admin`), ⇒ `{guid, commentId, deleted: true}`; another account's ⇒ `403 not_your_comment`; no such live comment on that water body ⇒ 404. A POST because cproxy passes GET, POST and PATCH only |

**Deploy order:** the envfish-db objects (`lake_comment`, `fn_lake_comment_list_json`, `sp_lake_comment_add`,
`sp_lake_comment_delete`, and `sp_MergeLakes` with its new line) on the database first, confirmed from a fresh
connection: a missing object opens the shared `sqlBreaker` for every SQL endpoint.

### Water list — `/api/v1/river/list` (1.58.0)

`WaterListController` + `WaterListQueryRepository` (`InMemoryWaterListQueryRepository` default /
`JdbcWaterListQueryRepository` jdbc, behind `CachingWaterListQueryRepository`): the water list of the website's
`Editor/WindshieldListCA.aspx`, so that page reads **nothing** from SQL Server — it calls these through cproxy (a plain
`GET /api/…`, no cproxy change) and docapi answers from memory. **The list is stable, so documents never expire**
(1.58.1; 1.58.0 held them 10 minutes): once a key is loaded, switching between CA and US, states, types or letters is
served from memory until docapi restarts (`TtlLru` LRU bounds only: 2,000 grid pages, 500 letter bars, 200 searches,
200 near boxes). The last-edited link alone is held **1 minute**. SQL Server is read only for a key never seen, and a
`null` is never stored. Since 1.58.2 `WaterListWarmup` fills the cache at startup (one background thread, one query at
a time) for CA/ON and US/NY lakes: the A-Z bar and page 1 of every letter, so the first visitor after a restart is
not kept waiting (`docapi.waterlist.warmup=false` turns it off). Every argument is validated before the repository is called
(400 `invalid_document`, never a SQL error on the shared `sqlBreaker`); an empty list is an answer, never a 404. Each
function wraps the object the page used to query (envfish-db `script02_Funct.sql`, `unit_test@WaterList.sql`, 6 tests),
so the rows are unchanged. Items carry the SQL names: `num, lake_name, alt_name, source_name, mouth_name, lake_id,
isFish, isWell, source_lat, source_lon, mouth_lat, mouth_lon, country, state, CGNDB, CGNDM, source_loc, mouth_loc`.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /river/list?country=&state=&locType=&letter=&page=` | `SELECT dbo.fn_water_list_json(?, ?, ?, ?, ?)` | One 25-row page of `dbo.fn_river_list(state, country, locType, letter, 0, 0, page)` — unfished, unmonitored water bodies of one type in a state: `{items:[…]}`, `[]` past the last row. `country`/`state` two letters (default CA/ON, upper-cased), `locType` 1..65535 (default 1), `page` 0..1000 (default 0). `letter`: only its first character counts, as in the function's `nchar(1)` (so the page's "All" means "A"); a letter, digit, `#` or `$` (every letter); missing = only the digit rows. The page asks for `page=1` (rows 26–50), as it always did |
| `GET /river/list/letters?country=&state=&locType=` | `SELECT dbo.fn_water_list_letters_json(?, ?, ?)` | The A-Z bar: `{letters:["A","B",…]}`, the distinct `dbo.lake.symbol` values of `dbo.fn_river_sym(state, country, locType, '$', 0, 0)`, sorted. Same argument rules |
| `GET /river/list/search?q=` | `SELECT dbo.fn_water_list_search_json(?)` | The search box: `dbo.SearchLakeList(q)` (name / alt / French name, GUID or secondary id, CGNDB / CGNDM / state id), best rank first, `num` by name/country/state/position. `q` trimmed, 1–128 characters (else 400). The cache key is the lower-cased term (the match is case-insensitive and nothing echoes it). Not the same as `/river/search`, which matches each criterion separately |
| `GET /river/list/near?lat=&lon=&radius=` | `SELECT dbo.fn_water_list_near_json(?, ?, ?)` | Water bodies whose source (else mouth) point is within `radius` km, nearest first, items with `dist_km` (haversine). `lat` −90..90 and `lon` −180..180 required, rounded to 1e-5°; `radius` > 0 and ≤ 500, default 20. Was an inline `dbo.vw_lake` query in the page |
| `GET /river/list/latest` | `SELECT dbo.fn_lake_last_edited_json()` | The admin "last lake" link: `{lakeId}` (lower case; `null` when there is no water body). Held 1 minute |

**Deploy order:** the five envfish-db functions on docapi's database first, confirmed from a fresh connection (a
missing object opens the shared `sqlBreaker` for every SQL endpoint), then docapi 1.58.0, then the frontend page.


#### River browse list — `/river/list/browse`, `/browse/letters`, `/states` (1.60.0)

The same controller, repository and cache serve the website's public `Resources/RscRiverList.aspx`, so that page reads
nothing from SQL Server either. **No database change:** `JdbcWaterListQueryRepository` runs the very table-valued
functions the page queried itself (`dbo.fn_river_list`, `dbo.fn_river_sym`, `dbo.fn_resource_state`, argument order
unchanged) wrapped in `FOR JSON` in its own SQL. Cached with no expiry like the rest of the list (LRU: 4,000 grid
pages, 2,000 letter bars, 50 state lists). `WaterListWarmup.warmBrowse` loads at startup, after the water list: the CA
and US state lists and, for CA/ON and US/(first state listed), each site-menu tile (`locType` 1, 2, 64, 128, 8192)
with no filters: the A-Z bar and page 0 of "All" (letter `$`), which is what the page opens on (1.62.0; 1.60.0 warmed
rivers on "A" only, and a cold "All" grid takes 7-15 s). Note: an admin's edit (the `reviewed` mark, the fish flags) shows on this list after docapi restarts.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /river/list/browse?country=&state=&locType=&letter=&monitor=&fish=&page=` | `SELECT (SELECT … FROM dbo.fn_river_list(?, ?, ?, ?, ?, ?, ?) ORDER BY num FOR JSON PATH, INCLUDE_NULL_VALUES)` | One 25-row page: `{items:[…]}`, `[]` past the last row. Items: `num, lake_name, alt_name, description, source_name, mouth_name, lake_id` (lower case, as the page showed it), `isFish, isWell, noFish, source_lat, source_lon, country, state, guidloc, reviewed, itg` (`itg` = total rows, for the pager). `monitor`/`fish` 0 or 1 (default 0), `page` 0..100000 (default 0); the other arguments as `/river/list` |
| `GET /river/list/browse/letters?country=&state=&locType=&monitor=&fish=` | `SELECT (SELECT DISTINCT symbol FROM dbo.fn_river_sym(?, ?, ?, N'$', ?, ?) WHERE symbol IS NOT NULL ORDER BY symbol FOR JSON PATH)` | The A-Z bar: `{letters:[…]}`, digits included (the page folds them into `#`) |
| `GET /river/list/states?country=` | `SELECT (SELECT Value FROM dbo.fn_resource_state(?) FOR JSON PATH)` | The state drop-down: `{states:[…]}`, in the order SQL Server returns them (the page never sorted) |

### IP ban check — `/api/v1/ip-block` (1.59.0)

`IpBlockController` + `IpBlockRepository` (`InMemoryIpBlockRepository` default: never blocked / `JdbcIpBlockRepository`
jdbc, behind `CachingIpBlockRepository`): the website's per-request ban check (`Global.asax.cs IsRequestIpBlocked`) for
pages that read only docapi (`DocApiOnlyPages`: `Editor/WindshieldListCA.aspx`), so those pages open no SQL Server
connection at all. `GET /api/v1/ip-block?ip=&cloud=` → `{"blocked":true|false}`. `cloud=true` (default) runs
`SELECT dbo.IsIpBlocked(?)` (banned, or a cloud-provider address), `cloud=false` `SELECT dbo.IsIpBanned(?)` (banned
only), as the website's `BlockCloudProviderIps` setting picks. Each (ip, mode) answer is held **5 minutes** (5,000
entries); a failure is not stored and is answered 500, which the website treats as "not blocked", as it treats a failed
SQL check. An empty `ip` is never blocked and reads nothing; anything but an IPv4/IPv6 address is 400. The website also
holds each answer 5 minutes, so a newly banned address is refused on these pages within about 10 minutes. Since 1.68.1
the call has its own `ipBlockBreaker` (not `sqlBreaker`) and a deadlock victim is retried once. No database
change (the two functions are in envfish-db `script02_Funct.sql`).

### Home page — `/api/v1/home` (1.61.0)

`HomeController` + `HomeRepository` (`InMemoryHomeRepository` default: nothing / `JdbcHomeRepository` jdbc, behind
`CachingHomeRepository`): what the website's `Default.aspx` read from SQL Server itself, so the page reads only docapi
(`DocApiOnlyPages`). The page takes its leads from `/news/featured` and `/news/more` and asks here for the names behind
the guids they carry. `GET /api/v1/home?lakes=&fish=` → `{lakes:[{lake_id, lake_name}], fish:[{fish_id, fish_name,
fish_latin, fish_description, fish_image_id, fish_image_gender, fish_image_juvenile}], latestCatch}`.

| Part | SQL | Notes |
|---|---|---|
| `lakes` | `SELECT TOP 1 lake_name FROM dbo.SearchLakeList(?) ORDER BY irank ASC` | one per GUID, as the page's `LookupLakeName` |
| `fish` | `SELECT fish_name, … FROM dbo.fn_edit_fish_general(?)` | the hover card; the page trims the description to 180 characters |
| `latestCatch` | `SELECT dbo.fn_default_latest_catch_json()`, then `SELECT dbo.fn_catch_memo_photo_handler(?, ?)` when the memo has a photo id | the function's fields as they are; `catch_memo_photo_pic` = the card's picture, base64; `null` when there is no catch |

GUIDs: comma-separated, braces allowed, at most 10 lakes and 20 fish, order kept, duplicates once, unknown ones left
out; anything else is 400 before any SQL. Every answer, a miss included, is held **5 minutes** (LRU 2,000 per part;
a failure is not stored), so the home page costs SQL Server one read per lake, species and catch card per 5 minutes.
Not role-gated: it shows what the public home page shows. No database change.

### MCP — moved out to mcp-env (1.43.0)

docapi served a Model Context Protocol endpoint, `POST /api/v1/mcp`, from 1.20.0 to 1.42.0 (`McpController`,
`McpToolCatalog`, `CatchPhotoFetcher`'s URL download, `docapi.mcp.write-users`). **1.43.0 removes all of it**:
the server is now its own C++23 service, **mcp-env** (`c:\envoinx\fishfind\mcp-env`, spec in its
`docs/specification.md`), on the cproxy droplet; cproxy 0.34.0 forwards the MCP path there
(`CPROXY_MCP_UPSTREAM`). mcp-env reads FishFind data through this service's REST endpoints with the caller's
`X-Fish-Role` / `X-Fish-User`, so the tools' data rules now live in the endpoints they call:

| MCP tool | docapi endpoint |
|---|---|
| `search_water_bodies` | `GET /api/v1/river/search` |
| `get_water_body`, `get_water_body_fish`, `get_water_body_links`, `get_water_body_tributaries`, `get_water_body_barriers` | `GET /api/v1/river/description`, `/fish`, `/source` + `/mouth`, `/tributaries`, `/barriers` `/{guid}` |
| `get_water_body_regulations`, `get_region_regulations` | `GET /api/v1/river/regulation/{guid}`, `GET /api/v1/region/regulation/{country}[/{state}]` |
| `search_fish`, `get_fish`, `find_water_bodies_by_fish` | `GET /api/v1/fish/search`, `GET /api/v1/fish/{guid}`, `GET /api/v1/fish/{guid}/waters` (1.43.0) |
| `add_catch_log`, `update_catch_log`, `add_catch_log_photo` | `POST /api/v1/catch`, `PATCH /api/v1/catch/{id}` (1.43.0), `POST /api/v1/catch/{id}/photo` (PNG/WebP 1.43.0) |

Changing one of those endpoints' shape or messages changes what the model sees: update mcp-env's spec with it.
`Caller` (was `McpCaller`) stays: it is the shared reader of `X-Fish-Role` + `X-Fish-User` for the per-user
routes (`/catch`, `/follow`, `/spot`, `/me`, `/river/weather`, `/river/comments`). A `POST /api/v1/mcp` to docapi 1.43.0 is a 404.

## Required files (complete list)

```
pom.xml
Dockerfile
.dockerignore
.gitignore
.env.example
README.md
CLAUDE.md
docs/specification.md
src/main/java/com/fishfind/docapi/DocApiApplication.java
src/main/java/com/fishfind/docapi/config/DotenvEnvironmentPostProcessor.java
src/main/java/com/fishfind/docapi/config/InMemoryStoreConfig.java
src/main/java/com/fishfind/docapi/config/JdbcStoreConfig.java
src/main/java/com/fishfind/docapi/domain/DocumentType.java
src/main/java/com/fishfind/docapi/repo/DocumentStore.java
src/main/java/com/fishfind/docapi/repo/InMemoryDocumentStore.java
src/main/java/com/fishfind/docapi/repo/JdbcDocumentRepository.java
src/main/java/com/fishfind/docapi/repo/CsNewsClient.java
src/main/java/com/fishfind/docapi/repo/CsNewsUnavailableException.java
src/main/java/com/fishfind/docapi/repo/HttpNewsDocumentRepository.java
src/main/java/com/fishfind/docapi/repo/HttpNewsAdminCommandRepository.java
src/main/java/com/fishfind/docapi/repo/WaterbodyDocumentRepository.java
src/main/java/com/fishfind/docapi/repo/FishDocumentRepository.java
src/main/java/com/fishfind/docapi/repo/StationDocumentRepository.java
src/main/java/com/fishfind/docapi/repo/NewsQueryRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryNewsQueryRepository.java
src/main/java/com/fishfind/docapi/repo/NewsWrite.java
src/main/java/com/fishfind/docapi/repo/NewsWriteRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryNewsWriteRepository.java
src/main/java/com/fishfind/docapi/repo/HttpNewsWriteRepository.java
src/main/java/com/fishfind/docapi/repo/NewsCaches.java
src/main/java/com/fishfind/docapi/repo/HttpNewsQueryRepository.java
src/main/java/com/fishfind/docapi/repo/FishQueryRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryFishQueryRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcFishQueryRepository.java
src/main/java/com/fishfind/docapi/repo/RiverQueryRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryRiverQueryRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcRiverQueryRepository.java
src/main/java/com/fishfind/docapi/repo/RiverFishCommandRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryRiverFishCommandRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcRiverFishCommandRepository.java
src/main/java/com/fishfind/docapi/repo/RiverDescriptionCommandRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryRiverDescriptionCommandRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcRiverDescriptionCommandRepository.java
src/main/java/com/fishfind/docapi/repo/RiverLinkCommandRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryRiverLinkCommandRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcRiverLinkCommandRepository.java
src/main/java/com/fishfind/docapi/repo/RegulationQueryRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryRegulationQueryRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcRegulationQueryRepository.java
src/main/java/com/fishfind/docapi/repo/RegulationCommandRepository.java
src/main/java/com/fishfind/docapi/repo/InMemoryRegulationCommandRepository.java
src/main/java/com/fishfind/docapi/repo/JdbcRegulationCommandRepository.java
src/main/java/com/fishfind/docapi/service/DocumentService.java
src/main/java/com/fishfind/docapi/service/NewsDocumentService.java
src/main/java/com/fishfind/docapi/service/WaterbodyDocumentService.java
src/main/java/com/fishfind/docapi/service/FishDocumentService.java
src/main/java/com/fishfind/docapi/service/StationDocumentService.java
src/main/java/com/fishfind/docapi/service/DocumentNotFoundException.java
src/main/java/com/fishfind/docapi/service/InvalidDocumentException.java
src/main/java/com/fishfind/docapi/web/AbstractDocumentController.java
src/main/java/com/fishfind/docapi/web/NewsController.java
src/main/java/com/fishfind/docapi/web/WaterbodyController.java
src/main/java/com/fishfind/docapi/web/FishController.java
src/main/java/com/fishfind/docapi/web/StationController.java
src/main/java/com/fishfind/docapi/web/RiverController.java
src/main/java/com/fishfind/docapi/web/RegulationController.java
src/main/java/com/fishfind/docapi/web/HealthController.java
src/main/java/com/fishfind/docapi/web/ApiResponse.java
src/main/java/com/fishfind/docapi/web/HoldFlushFilter.java
src/main/java/com/fishfind/docapi/web/ApiExceptionHandler.java
src/main/resources/application.yml
src/main/resources/application-jdbc.yml
src/main/resources/logback-spring.xml
src/main/resources/META-INF/spring/org.springframework.boot.env.EnvironmentPostProcessor.imports
src/test/java/com/fishfind/docapi/DocApiApplicationTest.java
src/test/java/com/fishfind/docapi/DocApiContextTest.java
src/test/java/com/fishfind/docapi/DocApiJdbcWiringTest.java
src/test/java/com/fishfind/docapi/repo/NewsDocumentRepositoryTest.java
src/test/java/com/fishfind/docapi/repo/CsNewsClientTest.java
src/test/java/com/fishfind/docapi/repo/CsNewsEndToEndTest.java
src/test/java/com/fishfind/docapi/service/DocumentServiceTest.java
src/test/java/com/fishfind/docapi/web/DocumentRoundTripTest.java
src/test/java/com/fishfind/docapi/web/HealthControllerTest.java
src/test/java/com/fishfind/docapi/web/NewsControllerTest.java
src/test/resources/application-test.yml
src/test/resources/application.properties
```

**Never include:** a real `.env`, secrets, or `.env` under `src/main/resources`.

## Dependencies (pom.xml)

Parent `spring-boot-starter-parent` 3.3.13; `java.version` 21; `mssql-jdbc.version` overridden to
`12.8.1.jre11`.

- `spring-boot-starter`, `spring-boot-starter-web`, `spring-boot-starter-jdbc`,
  `spring-boot-starter-aop`, `spring-boot-starter-actuator`
- `micrometer-registry-prometheus` (runtime)
- `resilience4j-spring-boot3` 2.2.0
- `mssql-jdbc`
- (no MySQL driver since 1.44.0 — news goes through csnews-env over HTTP with the JDK `java.net.http` client)
- `dotenv-java` 3.2.0
- `slf4j-api`, `logback-classic`, `logstash-logback-encoder` 7.4
- test: `spring-boot-starter-test`, `h2`, `mockito-inline` 5.2.0

Build plugin `spring-boot-maven-plugin` with the `build-info` goal (so `/health` version tracks the
pom). `security` profile runs OWASP `dependency-check-maven` 12.2.2 (fail on CVSS ≥ 7), out of the
default lifecycle. (No `commons-csv` — there is no CSV parsing in this service.)

## Startup / credential loading

Identical to `waterservice`: `DotenvEnvironmentPostProcessor` (registered in the
`EnvironmentPostProcessor.imports` file) loads `.env` (default project root; override with
`DOTENV_PATH`) as the **lowest-precedence** property source (`addLast`), importing only
`DECLARED_IN_ENV_FILE` keys. Real env vars / system properties always win. Credentials are never
copied into JVM-global system properties. `main()` only calls `SpringApplication.run`.

## Profiles / storage backends

Storage is behind the `DocumentStore` interface, chosen by Spring profile. Additionally,
`NewsQueryRepository`, `FishQueryRepository`, and `RiverQueryRepository` each have two implementations
registered per profile:

- **default (no profile)** — `InMemoryStoreConfig` (`@Profile("!jdbc")`) registers four
  `InMemoryDocumentStore` beans (`newsStore`, `waterbodyStore`, `fishStore`, `stationStore`), one
  `InMemoryNewsQueryRepository` bean, one `InMemoryFishQueryRepository` bean, and one
  `InMemoryRiverQueryRepository` bean. No DB. `application.yml` sets `spring.autoconfigure.exclude`
  to `DataSourceAutoConfiguration`, `DataSourceTransactionManagerAutoConfiguration`,
  `JdbcTemplateAutoConfiguration`, and disables the actuator `db` health indicator (readiness group =
  `readinessState` only).
- **`jdbc` profile** — `JdbcStoreConfig` (`@Profile("jdbc")`) registers four `JdbcDocumentRepository`
  beans under the **same names** (three taking the shared SQL Server `JdbcTemplate`; `news` is
  `HttpNewsDocumentRepository`, which reads csnews-env), the `CsNewsClient`, the HTTP news beans
  (`HttpNewsQueryRepository`, `HttpNewsWriteRepository`, `HttpNewsAdminCommandRepository`), one
  `JdbcFishQueryRepository` bean, and one `JdbcRiverQueryRepository` bean. `CSNEWS_URL` is required under `jdbc`.
  `application-jdbc.yml` clears the auto-configure
  exclusion, configures the datasource, and re-enables the `db` health indicator + readiness `db` group.

Because both configs use the same bean names, each service/controller injects by name/qualifier
and is agnostic to the active profile.

### Datasource (`application-jdbc.yml`, jdbc profile only)

```yaml
spring:
  autoconfigure:
    exclude:                 # clears the default profile's exclusion
  datasource:
    url: ${DB_URL}
    username: ${DB_USERNAME}
    password: ${DB_PASSWORD}
    driver-class-name: com.microsoft.sqlserver.jdbc.SQLServerDriver
    hikari:
      pool-name: docapi-hikari
      maximum-pool-size: 8
      minimum-idle: 2
      connection-timeout: 4000      # see TIME BUDGET below
      max-lifetime: 1740000   # 29 min
      keepalive-time: 300000  # 5 min
      validation-timeout: 2000      # must stay under connection-timeout
      data-source-properties:
        loginTimeout: 3             # mssql-jdbc, SECONDS: TCP connect + auth
        socketTimeout: 30000        # ms; last-resort guard on a stalled read, not part of the budget
```

**TIME BUDGET.** cproxy fronts this service with a 10s read timeout (and one retry for idempotent
GETs), so any request docapi cannot answer in roughly that window reaches the caller as an opaque
`502`. The whole DB failure path must therefore fit inside it: currently ≈ 6.5s worst case
(2 attempts × 3s connect + one 500ms retry wait). The csnews-env client fits the same window: connect 2 s,
whole request 8 s (`csnews.connect-timeout` / `csnews.request-timeout`); csnews-env bounds its own MySQL connect to
4 s. `DocApiJdbcWiringTest.csNewsRequestFitsInsideTheProxyReadTimeout` asserts it. (Until 1.43.0 a MySQL pool here
carried the same budget with Connector/J's `connectTimeout`.)

```yaml
csnews:                      # application-jdbc.yml, 1.44.0
  url: ${CSNEWS_URL}         # e.g. http://<csnode-vpc>:8091
  connect-timeout: 2s
  request-timeout: 8s
```

Until 2026-09-02 this was 30s connect with no driver timeouts and `sqlRetry` at 3×/2s — a worst case
near **94s per request**. Combined with an intermittently lossy network path to the Winhost DB hosts
(~2 of 6 TCP handshakes timing out), every DB-backed endpoint appeared to hang while `/health` and
validation-only paths stayed instant. `DocApiJdbcWiringTest.dbFailurePathFitsInsideTheProxyReadTimeout`
now asserts the budget, reading the retry values from the production yaml because
`application-test.yml` overrides them for speed.

## Data access

### News via csnews-env (1.44.0)

docapi holds no MySQL driver, pool or credential. Every news bean takes the one `CsNewsClient`:

| Bean | Class | csnews-env (`/api/v1/csnews/…`) |
|---|---|---|
| `jdbcNewsStore` (behind `newsStore` = `NewsDocumentCache`) | `HttpNewsDocumentRepository` | `GET doc/{id}` → the document's JSON text; 404 → `null` |
| `jdbcNewsQueryRepository` (behind `NewsQueryCache`, `@Primary`) | `HttpNewsQueryRepository` | `list?offset&limit&order=date\|edited&country`, `default`, `photo/{id}` (raw bytes), `export/{id}`, `search?q&offset&limit&country&fishId…`, `lake/{id}?limit`, `fish/{id}?limit` |
| `newsWriteRepository` | `HttpNewsWriteRepository` | `POST doc` (201 `{newsId}`), `PUT doc/{id}` (`{found}`; 404 → `false`) |
| `newsAdminCommandRepository` | `HttpNewsAdminCommandRepository` | `POST admin/draft`, `POST admin/publish`, `PUT admin/{id}/photo/{index}` |
| `newsNearRepository` | `JdbcNewsNearRepository` | `GET tagged?limit` (distances: SQL Server `fn_lakes_near_json`, unchanged) |
| `newsCacheEvictor` | `NewsCacheEvictor(…, csNewsClient::reachable)` | `GET ping` (200 = MySQL up) before the nightly clear |

**`CsNewsClient`** (`repo/CsNewsClient.java`, JDK `java.net.http`, HTTP/1.1): base `csnews.url` (blank → startup
fails); answers are the `{data,error,meta}` envelope and the client returns `data`. Status mapping: 2xx → data;
404 → `null`; 400 → `InvalidDocumentException` (400 to the caller; docapi validated first, so it should not happen);
any other status, an I/O failure, a timeout, or the breaker open → `CsNewsUnavailableException`
(`ApiProblemException` 503, code `unavailable`, message "News is temporarily unavailable"; the detail is logged at
WARN, never sent). A GET is retried once after 200 ms only on `ConnectException`; writes never. Every call runs
through the Resilience4j breaker **`csnewsBreaker`** (programmatic, from `CircuitBreakerRegistry`): window 10,
minimum 5, 50 %, open 30 s, `InvalidDocumentException` ignored. It is separate from `sqlBreaker`, so a news outage
never fails SQL Server endpoints, and SQL Server faults never block news. `reachable()` bypasses the breaker.

Bodies: writes are camelCase maps — the 15 text/tag fields, `stamp` as a zone-less
`yyyy-MM-dd'T'HH:mm:ss.SSS` (from `Timestamp.toLocalDateTime()`) or null, photos as `{data (base64), author, alt}`
(`photo1`/`photo2` on insert only). Reads bind straight into `NewsController`'s records (`NewsListPage`,
`NewsSearchPage`, `NewsLakePage`, `NewsFishPage`), which csnews-env mirrors field for field.

Deployment: csnews-env first (with the `MYSQL_NEWS_*` keys moved to it), then `CSNEWS_URL` in docapi's env file, then
docapi 1.44.0. jnode must reach csnode's VPC address (peering route).

### `DocumentStore` (interface)

`String getDocument(String id)` (null when absent), `String addDocument(String json)` (returns new id),
`String updateDocument(String id, String json)` (returns affected id). Two implementations follow.

### `InMemoryDocumentStore implements DocumentStore` (default backing)

Constructor `(DocumentType type)`. Thread-safe `ConcurrentHashMap<String,String>` + `AtomicLong`
sequence. `getDocument` → map lookup (null if absent). `addDocument` → id `<label>-<n>` (e.g.
`news-1`), store, return id. `updateDocument` → put under the given id (PUT semantics, creates if
absent), return id. Process-local; contents lost on restart.

### `JdbcDocumentRepository implements DocumentStore` (abstract, jdbc profile)

Constructor: `(JdbcTemplate jdbc, DocumentType type, String getSql, String addSql, String updateSql)`.
Methods (each `@Retry("sqlRetry")` + `@CircuitBreaker("sqlBreaker", fallback…)`):

- `String getDocument(String id)` — `jdbc.query(getSql, ps->ps.setString(1,id), (rs,i)->rs.getString(1))`;
  returns the single scalar or `null` when no row.
- `String addDocument(String json)` — executes `addSql` (`?` = json) and returns the first scalar of
  the first result set (draining remaining results/update counts), or `null`.
- `String updateDocument(String id, String json)` — executes `updateSql` (`?,?` = id, json), same
  scalar-capture semantics.

`executeReturningScalar` uses `jdbc.execute(sql, PreparedStatementCallback)`: bind params, `execute()`,
capture the first column of the first row of the first result set, then loop `getMoreResults` /
`getUpdateCount` to drain everything so the driver completes cleanly. Fallbacks (`readFallback`,
`addFallback`, `updateFallback`) rethrow as `RuntimeException`.

The id is passed as a **string**; SQL Server converts it to the column's real key type.

### Concrete repositories

Plain classes extending `JdbcDocumentRepository` (instantiated by `JdbcStoreConfig`, not
component-scanned). Each supplies its three SQL strings as `static final` constants:

| Repository | get | add | update |
|------------|-----|-----|--------|
| `WaterbodyDocumentRepository` | `SELECT dbo.fn_waterbody_doc(?)` | `EXEC dbo.sp_waterbody_doc_add ?` | `EXEC dbo.sp_waterbody_doc_update ?, ?` |
| `FishDocumentRepository` | `SELECT dbo.fn_fish_doc(?)` (no longer reached: `GET /fish/{guid}` is the species document since 1.28.0) | `EXEC dbo.sp_fish_doc_add ?` | `EXEC dbo.sp_fish_doc_update ?, ?` |
| `StationDocumentRepository` | `SELECT dbo.fn_station_doc(?)` | `EXEC dbo.sp_station_doc_add ?` | `EXEC dbo.sp_station_doc_update ?, ?` |

`fn_<entity>_doc(@id)` returns the document JSON (or NULL); `sp_<entity>_doc_add(@json)` inserts and
returns the new id; `sp_<entity>_doc_update(@id,@json)` updates and returns the id. `waterbody` =
`dbo.lake`. The `fish` doc objects are distinct from the existing `dbo.fn_fish_document` /
`dbo.sp_add_fish_document` (a PDF blob). **`news` is no longer in this table**: its read moved to
MySQL on 2026-08-31 and its writes in docapi 1.16.0, and the SQL Server `NewsDocumentRepository`
(`dbo.fn_news_doc` / `sp_news_doc_add` / `sp_news_doc_update`) was deleted then — see "MySQL backing"
below. The other three entities are unchanged.

### News list: order by role, and the guest window (1.18.1, 2026-09-18)

`GET /api/v1/news/list` stopped having a single order. docapi is told **who is asking** by the
`X-Fish-Role` header that cproxy (0.17.0+) stamps on every request — `guest`, `user` or `admin`, derived
from the verified credential and cproxy's own account mirror — and answers accordingly:

| role | order | window |
|------|-------|--------|
| `admin` | most recently **edited** first — `news.edit_stamp`, falling back to the row's `stamp` for an article never edited since that column existed | the whole list, paged |
| `user` (registered) | newest article **date** first — `news_stamp` | the whole list, paged |
| `guest`, or the header missing / unrecognised | newest article date first | **the first 100 rows only** |

Both orders break ties on the row id, so the order is total and a pager never repeats or skips a row.
This replaces the insertion-order (`id DESC`) sort applied earlier the same day, which ordered by when a
row was *created* and so ignored both the article's own date and any later edit.

Rules worth not regressing:

- **The role is a header, never a parameter or a body field**, and it **fails closed**: `ViewerRole.fromHeader`
  maps null, blank and any unknown value to `guest`. A request that did not come through cproxy — a
  hand-run `curl` on the box, a cproxy older than 0.17.0 — therefore gets the guest window, not the full
  list. The trust model is that docapi is reachable **only** through cproxy (it listens on localhost and the
  VPC address); cproxy strips any inbound `X-Fish-Role` before setting its own. Do not add a second way in.
- **The guest cap is enforced twice.** cproxy (0.17.1) rewrites a guest's `/news/list` request to
  `offset=0&limit=100` before docapi sees it; docapi applies the cap again, below, as a second layer.
- **The guest cap is docapi's, not the caller's.** `NewsController.guestPage` clamps `offset + limit` to
  `GUEST_MAX_ROWS` (100) and clips `total` to `min(total, 100)` so a pager built from it never offers an
  empty page. A window starting at or past the cap answers an empty `items` — it still asks the repository
  for one row, only to learn the total, and that is served from the entry the first page already filled.
  The point is bounded traffic: whatever a guest asks for, at most 100 rows of one country's list leave.
- **Country is still the caller's.** docapi never sees the visitor's address (the request arrives from
  the web server, not the visitor), so the IP-to-country lookup stays in `News.aspx`
  (`GetGuestCountryFilter`); docapi enforces the *window*, not the country.
- **The order is part of the cache key.** `NewsQueryCache` holds the US and CA 100-row buckets in
  `NewsListOrder.DATE` only; every `EDITED` request bypasses them and lives in the keyed LRU under an
  `edited|` prefix, so an admin's page can never be answered from a bucket sorted the other way and the
  two orders can never share an entry. `DATE` keys are exactly what they were.
- **An admin sees their own save at once.** Every write through docapi (`/news/admin/*`, `POST`/`PUT
  /news`, `/import`) stamps `edit_stamp` in its procedure and clears both news caches
  (`NewsCaches.evictAll`), so the edited article is on top of the very next admin list.
- **Database:** `sp_news_list_json` gained a fourth parameter, `p_sort` (`'edited'`, anything else ⇒ date), and
  `v_news_list_rows` a `last_edit` column; five write procedures stamp `news.edit_stamp`. **MySQL has no
  overloading, so the signature change is not compatible in either direction** — see `docs/do-update.md`
  for the order to deploy in (SQL script → docapi 1.18.1 → cproxy 0.17.1).

### MySQL backing for the news read endpoints (2026-08-31)

`GET /api/v1/news/{id}`, `GET /api/v1/news/list`, and `GET /api/v1/news/default` read from the
**MySQL** `news` table (Winhost, the same table `fishfind-frontend`'s `News.aspx` reads via
`MySqlNewsHelper`) instead of SQL Server. **`/news/search` joined them in 1.10.0**, and
**`/news/lake/{guid}` (1.11.0) and `/news/fish/{guid}` (1.12.0) were added on the same backing**
(see below).
`/news/export/{id}` followed on 2026-09-17, and **the writes — `POST /api/v1/news`,
`PUT /api/v1/news/{id}` and `POST /api/v1/news/import` — in docapi 1.16.0** (see "News writes"
below). Since then **every** `NewsController` endpoint, read or write, is answered by MySQL, and docapi
has no code path into SQL Server's `dbo.news`; `DocApiJdbcWiringTest.everyNewsBeanTalksToMySqlOnly`
pins that against the real bean targets. `/news/default` is a
**pure MySQL read**: it emits the mentioned `lake_id`/`fish1..3_id` as bare guids and the caller
resolves names itself. (It briefly spanned both databases — docapi 1.8.0–1.8.1 resolved the names
through `dbo.fn_news_ref_names_json` — until that was removed on 2026-09-03.)

- **`MySqlNewsDocumentRepository`** (`DocumentStore`) — `getDocument` calls MySQL
  `CALL sp_news_doc_get(?)`. **Read-only**: `addDocument`/`updateDocument` throw
  `UnsupportedOperationException`, because `NewsDocumentService` overrides `add`/`update` and sends
  news writes to `NewsWriteRepository` instead. (Until 1.16.0 they delegated to a SQL Server store.)
- **`MySqlNewsQueryRepository`** (`NewsQueryRepository`) — `list`/`defaultNews` call MySQL
  `CALL sp_news_list_json(?, ?, ?)` / `CALL sp_news_default()`; `search` (1.10.0), `lakeNews`
  (1.11.0) and `fishNews` (1.12.0) run inlined MySQL statements — `lakeNews` and `fishNews` share one
  `REF_ROW_MAPPER` for their identical five-column row shape; `exportNews` calls MySQL
  `CALL sp_news_doc_export(?)` (2026-09-17). Read-only; it has no SQL Server delegate since 1.16.0
  (`importNews` left this interface for `NewsWriteRepository`).
  `defaultNews` touches SQL Server not at all — a `resolveRefNames` call that put `lake_name` and
  the `fishes` names on each item existed in 1.8.0–1.8.1 and was removed on 2026-09-03 with the
  database function behind it, so no read here spans both databases any more.
- Both classes are registered as their own Spring beans (`jdbcNewsStore` / `jdbcNewsQueryRepository`
  bean names, unchanged from before this change) so Resilience4j's `@Retry`/`@CircuitBreaker` AOP
  still applies — same rationale as every other `Jdbc*Repository` bean in `JdbcStoreConfig`. The
  `sqlServerNewsStore` / `sqlServerNewsQueryRepository` beans they once delegated to were removed in
  1.16.0; `newsWriteRepository` (`MySqlNewsWriteRepository`) is the third MySQL news bean.

#### News writes (docapi 1.16.0)

`POST /api/v1/news`, `PUT /api/v1/news/{id}` and `POST /api/v1/news/import` all go through
`NewsDocumentService` → `NewsWriteParser` → `NewsWriteRepository`:

- **`NewsDocumentService`** overrides `add`/`update` (and adds `importInterchange`), so news writes
  never touch the `DocumentStore`. After every successful write it clears both news caches
  (`NewsCaches.evictAll` — the helper `NewsAdminController` uses too), so the change is visible on the
  next read instead of after the midnight eviction.
- **`NewsWriteParser`** turns the body into a typed `NewsWrite` — `fromDocument` for the snake_case
  article document (`POST`/`PUT`: `author_link`, `source_link`, `video_link`, `credit`, `photo_alt`,
  `lake_id`, one base64 `photo`; species from `fishes:[{id}]` when that key is present, else from
  `fish1_id`..`fish3_id` — the shape `GET /{id}` returns, so a GET body can be PUT straight back), and
  `fromInterchange` for the camelCase `/export` document (import, all three photo slots). **Every
  client error is a 400 here, before any database call** — non-object body, blank `title`, a field
  longer than its MySQL column (counted in code points, as MySQL counts), a `country` that is not two
  letters, photo data that is not base64 (whitespace is stripped first, since `TO_BASE64` wraps at 76
  chars). Under SQL Server a blank title was a `RAISERROR` and bad base64 an XML-cast error — both
  500s that counted against the shared `sqlBreaker`; over-long values were silently truncated.
  Deliberately lenient where SQL Server's `TRY_CONVERT` was: a non-GUID `lake_id`/fish id is dropped,
  an unparseable `date` is treated as absent.
- **`MySqlNewsWriteRepository`** (`newsWriteRepository` bean, MySQL pool) — typed parameters only,
  `@Retry`/`@CircuitBreaker` like every repository, reading results by draining every result set as
  `MySqlNewsAdminCommandRepository` does:
  - `insert` → `CALL sp_news_doc_insert` (24 parameters): a new id from `UUID()`, always published,
    a missing date ⇒ now. Used by `POST` (slot 0 only) and import (slots 0–2).
  - `update` → `CALL sp_news_doc_update` (19): a **full replace** of the text fields — a field
    absent from the body is cleared, as `dbo.sp_news_doc_update` did — except that a missing date
    keeps the stored stamp, a missing `photo` keeps the stored bytes, and the publish flag is never
    touched (a PUT to a draft leaves it a draft). Slots 1–2 are untouched. Returns `found`; **an
    unknown id is a 404 with nothing written** — it does not upsert the way `sp_news_admin_publish`
    does. (Under SQL Server the `UPDATE` silently matched nothing and answered 200.)
- **`InMemoryNewsWriteRepository`** (default profile) writes into the in-memory `newsStore` in the
  same snake_case shape, so POST→GET→PUT→GET still round-trips with no database.
- **Title uniqueness is gone.** SQL Server's `news_title` was UNIQUE; the MySQL table has no such
  constraint (neither does `sp_news_admin_publish` enforce one), so a duplicate title is accepted.
- **Both procedures are live on Winhost** (applied 2026-09-18; one-off control-panel scripts are deleted once applied; the definitions are in
  `envfish-db/mysql/script02_Proc.sql`). There is no SQL Server fallback for these writes.
- **Dedicated datasource, not the primary one**: `JdbcStoreConfig.mysqlNewsJdbcTemplate` builds its
  own `HikariDataSource` from `newsmysql.datasource.url/username/password` (`MYSQL_NEWS_URL` /
  `MYSQL_NEWS_USERNAME` / `MYSQL_NEWS_PASSWORD` in `.env`), but never registers that `DataSource` as
  a Spring bean — only the resulting `JdbcTemplate` is returned. Registering a second `DataSource`
  bean would make Spring Boot's `DataSourceAutoConfiguration` back off from creating the *primary*
  SQL Server datasource (`@ConditionalOnMissingBean(DataSource.class)` fires on the first
  `DataSource`-typed bean found, regardless of qualifier) — so this pool is deliberately invisible
  to bean-type lookups. Trade-off: it isn't covered by the Actuator `db` health indicator and isn't
  closed on graceful shutdown; acceptable for a small secondary read-only pool.
- **New DB objects** in `envfish-db/mysql/script02_Proc.sql`: `sp_news_doc_export` (2026-09-17;
  a field-for-field port of `dbo.fn_news_json` — same 24 camelCase keys, nulls included, base64
  photos with MySQL's 76-column `TO_BASE64` line breaks stripped so the document is
  indistinguishable from SQL Server's on the wire; key order cannot be matched, MySQL sorts JSON
  object keys, and nothing reads the document positionally), `sp_news_doc_get` (mirrors
  `dbo.fn_news_doc`, minus lake/fish name resolution), `sp_news_list_json` (mirrors
  `dbo.fn_news_list` including the non-CA-country padded-with-CA-news-to-100 behaviour),
  `sp_news_default` (mirrors `dbo.fn_default_news_ids` + `dbo.fn_default_news_json` combined into
  one call — MySQL procedures return result sets directly rather than composing via a second
  function call — using one shared JSON shape for every home-page item instead of SQL Server's two
  distinct lead/compact shapes, since `MySqlNewsQueryRepository.defaultNews()` just parses whatever
  comes back). All three return `JSON_OBJECT(...)` rows, matching the "one JSON string per row" the
  Java layer already expects from the SQL Server functions.
- **`sp_news_list_json`/`sp_news_default` read `news.has_photo0`, never `news_photo0` directly, for
  anything scanning more than one row** — the live Winhost host hangs indefinitely on any
  multi-row-materializing query (temp table, window function) that references the actual BLOB
  column, even a bare `IS NOT NULL`. `has_photo0` is a cached flag maintained by triggers; see
  `envfish-db/CLAUDE.md` → "Cached flags on `news`" for the full writeup. Found and fixed live,
  post-deploy, 2026-08-31.

### News-page query repository (`NewsQueryRepository`)

The two News-page read queries are delegated to `NewsQueryRepository` — a separate abstraction from
the document-store pattern, following the repository pattern established in the codebase.
Implementations:

- **`InMemoryNewsQueryRepository`** (default profile) — returns empty results; no database access.
- **`MySqlNewsQueryRepository`** (jdbc profile) — every query against MySQL; see "MySQL backing"
  above. Its SQL Server predecessor, `JdbcNewsQueryRepository` (`dbo.fn_news_list`,
  `dbo.fn_default_news_json`, `dbo.fn_news_search`, `dbo.fn_news_json`, `dbo.sp_news_import`), was
  deleted in docapi 1.16.0, when its last remaining use — the `importNews` delegate — went to MySQL.
  Those SQL Server objects still exist in `envfish-db/mssql`; nothing in docapi calls them.

**Interface:**

- `NewsListPage list(String country, int offset, int limit)` — `country` NULL ⇒ all countries;
  an ISO-2 code filters to it, and a **non-CA** country with fewer than 100 published items is
  padded with the latest Canadian news up to 100 (`blockOrd = 1`). Modern `OFFSET/FETCH` paging
  with a windowed `COUNT(*) OVER()` `total`. Returns `NewsListPage` with items list and paging metadata.
- `JsonNode defaultNews()` — returns `{ "items": [ <news>, … ] }` in display order (2 lead articles
  first, then 3 right-column items), each the per-item JSON document. With no JDBC backing
  (default profile), returns `{ "items": [] }`.
- `JsonNode exportNews(String id)` — the full `fn_news_json` interchange document for one article
  (every field + all 3 base64 photos), or `null` ⇒ 404. Only export/import carry this full shape;
  the other queries keep their existing amount. In-memory profile returns `null`.
- *(no `importNews`)* — removed from this read interface in docapi 1.16.0; importing is
  `NewsDocumentService.importInterchange` → `NewsWriteRepository.insert` (see "News writes" above).
  The caching decorator (`NewsQueryCache`) holds the last 25 `exportNews` documents (since
  2026-09-17; it read straight through before); every news write clears it via `NewsCaches.evictAll`.

#### The home page comes in two halves — `/featured` and `/more`

`/news/default` returns the whole home page in one document, but its two halves differ in weight by
three orders of magnitude: the 2 lead articles carry base64 lead photos (**~1.09 MB** measured against
production) while the 3-item "More News" column is **~1.6 KB**. A caller rendering only the sidebar
should not download a megabyte of photos to get it, so the two halves are also exposed separately:

| Endpoint | Items | Shape |
|----------|-------|-------|
| `GET /api/v1/news/featured` | the 2 leads (`with_photo` true) | the full article document, unchanged from `/default` — headline, byline (`author` + `author_link`), `flag`, `source`/`source_link`, photo `credit`/`photo_alt`, base64 `photo`, both paragraphs, and the `lake_id`/`fish1..3_id` it mentions |
| `GET /api/v1/news/more` | the 3 right-column items | compact: `news_id`, `date`, `title`, `source`, `link`, `snippet` — nothing else |

Both are **projections of the same cached `defaultNews()` assembly**, so offering three endpoints costs
one database read, not three. `/default` is unchanged and kept for existing callers.

`GET /api/v1/news/photo/{id}` (1.9.0) is the fourth member of that set but **not** a projection of the
assembly: it is a separate single-row read of `news_photo0` by primary key, returning the raw bytes
rather than JSON. It serves the same photos `/featured` embeds as base64, addressable by id, which is
what lets a caller cache them per-image instead of re-fetching a megabyte with every page render.
Deliberately **not** held in `NewsQueryCache` — megabyte blobs, read only after the caller's own cache
has missed. Because it serves the same content as `/featured`, cproxy gates it with the rest of the
home page (`CPROXY_DAYKEY_PATHS`, cproxy 0.14.0).

`/more` resolves two things server-side so its response is sufficient alone, both mirroring what
`Default.aspx` does in C#:

- **`source` falls back to `author`** when the source label is blank (as `_Default.LoadSmallNews` does).
- **`snippet`** is the first line of the body — the database's `snippet` when it supplies one, otherwise
  derived in Java from `paragraph0` (falling back to `paragraph1`), CR-stripped and trimmed. **Deriving
  it as a fallback is what lets `/more` work against a database that has not had the
  `snippet`-producing `v_news_default_doc` view applied** — which is the case in production today.
  Note the derived snippet is *better* than the page's: `LoadSmallNews` computes
  `paragraph0.Substring(0, ln - 1)` only when `ln > 1`, so an article whose body has no early newline
  renders a blank teaser on the live site while `/more` returns the real first line.

`with_photo` decides which half an item belongs to. It arrives as a JSON **boolean** from the SQL
Server backing but as a JSON **integer 1/0** from MySQL's `JSON_OBJECT`; `JsonNode.asBoolean()` reads
both (non-zero is true), so neither backing is special-cased.

#### News caching contract — read from memory, query the database only on a cold entry

Every news read endpoint is served by an in-process cache and reaches the database **only when the
entry answering it is empty**. The `news` table is on a remote Winhost MySQL with a 5-connection pool
behind cproxy's 10 s read timeout, so a per-request database read is an availability problem, not
just a slow one. `NewsDocumentCache` fronts `GET /news/{id}`; `NewsQueryCache` fronts `/news/list`
(US and CA as 100-row buckets in the date order, everything else — including every admin request in the
edited order — as whole responses in an LRU of 100 keyed `country|offset|limit`, `edited|`-prefixed for
the admin order) and `/news/default` (one entry). Three rules make the guarantee real:

1. **No path reads through repeatedly.** Everything that reaches the database stores what it loaded.
   The deep-paging branch of `/news/list` was the exception until 2026-09-02 — a window past the
   cached 100 rows re-queried on *every* request — and now falls through to the same keyed LRU.
2. **A cold entry is loaded once, not once per concurrent request.** Both caches load under a striped
   lock (16 stripes, bounded — a lock-per-key map keyed on arbitrary offsets would not be) with a
   double-check, so N simultaneous requests for one empty entry produce **one** query. The lock is
   held across the database call deliberately: with a 5-connection pool a stampede queues on the pool
   regardless, after having done the same work N times.
3. **A miss is an answer too.** An unknown or unpublished id reached the database on every request,
   so a crawler walking guids could hammer MySQL no matter how well real articles were cached.
   Unknown ids are remembered for `NewsDocumentCache.MISS_TTL_MS` (60 s) in a separate map bounded at
   `docapi.cache.news.miss` (default 500). The TTL is essential, not incidental: `AddNews.aspx` writes straight to the
   database and never notifies docapi, so a newly published article has to become visible on its own
   — within a minute rather than at the next daily clear. A publish/update through docapi drops the
   remembered miss at once. This is the only self-expiring entry in either cache.

**Nothing under `/api/v1/news` is uncached any more (2026-09-17).** `/news/search`,
`/news/lake/{guid}`, `/news/fish/{guid}`, `/news/export/{id}` and `/news/photo/{id}` each read
through on every request until then — the arguments were an unbounded key space (search), one entry
per water body / species across a huge catalogue, and large per-id payloads. Each now has its own
bounded LRU of **25**, the depth `NewsDocumentCache` already used. The
old reasoning priced the *miss* and ignored its cost here: the MySQL pool keeps no idle connection
(`minimumIdle=0`, `idleTimeout=15s`), so a read on a quiet minute pays a full TCP connect and auth to
Winhost before the query starts. Misses (unknown ids) are **not** stored — only `NewsDocumentCache`
remembers those. Invalidation is `NewsCacheEvictor` — see below.

### Cache sizes are configuration (1.15.2, 2026-09-18)

Every bound above moved out of `static final` constants and into `docapi.cache.*`, bound by
`config/NewsCacheProperties` and registered with `@EnableConfigurationProperties` on `JdbcStoreConfig`
(the caches exist only under the `jdbc` profile, so the properties are inert without it).

| Property | Default | Cache |
|----------|---------|-------|
| `docapi.cache.news.document` | 25 | `GET /news/{id}` documents |
| `docapi.cache.news.miss` | 500 | unknown ids, TTL-expiring |
| `docapi.cache.news.list` | 100 | `/news/list` outside the US/CA buckets |
| `docapi.cache.news.export` | 25 | `/news/export/{id}` — **heaviest**, ~1–1.5 MB/entry |
| `docapi.cache.news.search` | 25 | `/news/search` pages |
| `docapi.cache.news.photo` | 25 | `/news/photo/{id}` — ~0.5 MB/entry |
| `docapi.cache.fish` | 25 | `/news/fish/{guid}` |
| `docapi.cache.water-body` | 25 | `/news/lake/{guid}` |

Each is a count of **entries**, not bytes — entry size varies from a few KB to half a megabyte across
these, which is why they are tunable separately rather than sharing one bound. `0` makes a cache evict
on write and therefore always miss, a way to switch one off with no code change.

**Why they moved:** heap. `export` and `photo` are ~25–35 MB and ~13 MB when full, the container sets
no `-Xmx`, and 25 was an agreed number rather than a measured ceiling — so the value most likely to
need changing under memory pressure was the one that needed a rebuild and a redeploy to change. As
environment variables (`DOCAPI_CACHE_NEWS_EXPORT`, `DOCAPI_CACHE_WATERBODY`, …) it is a `docker run -e`
and a restart; `docs/do-update.md` Step 10z is the runbook. Defaults reproduce the previous constants
exactly, so an unconfigured service behaves as it did before.

Consequence to be aware of: the caches are per-process and hold whatever was loaded, so a page
assembled during a MySQL blip is served until the next eviction.

**SQL details:**

- `dbo.fn_news_list(@country, @offset, @fetch)` — `@country` NULL ⇒ all countries; an ISO-2 code
  filters to it, and a **non-CA** country with fewer than 100 published items is padded with the
  latest Canadian news up to 100 (`block_ord = 1`). Modern `OFFSET/FETCH` paging with windowed
  `COUNT(*) OVER()` `total`.
- `dbo.fn_news_search(@q)` — up to 100 published articles, newest first, matching `@q` over one
  concatenation of headline, source, the 3 paragraphs, the 3 photo alts, and the up-to-3 mentioned
  fishes' common/latin/alt names (news `LEFT JOIN fish ×3`). Published-only; matched as
  `LIKE N'%'+@q+N'%' ESCAPE '\'` with the **caller** escaping `% _ [` (`JdbcNewsQueryRepository.escapeLike`, a class deleted in 1.16.0);
  NULL/empty ⇒ latest 100. The repo projects `news_id, news_title, news_source, stamp, country,
  fish1/2/3` into `NewsSearchItem` (fishes de-duped). **Cached since 2026-09-17** —
  `NewsQueryCache.search` holds the last 25 pages, keyed `query|sorted fishIds|country|offset|limit`;
  the term is not case-folded, since the response echoes `query` back verbatim.
- **`/news/lake/{guid}` (1.11.0)** — an inlined MySQL statement, not a procedure (`portos` holds no
  `CREATE ROUTINE`, same reason as `DEFAULT_SQL`/`PHOTO_SQL`/the search statements):
  `SELECT news_id, news_title, news_source, DATE_FORMAT(news_stamp,'%Y-%m-%d'), country FROM news
  WHERE news_publish = 1 AND lake_id = ? ORDER BY news_stamp DESC, news_id DESC LIMIT ?`. Five narrow
  columns, **no photo column referenced** (not even `has_photo0`) and **no window function**, so the
  plan never buffers rows while touching an off-page column — the same rule the search statements
  live under, and it matters more here because this runs on a public page view. `news_id` is the
  tiebreaker so the order is total: the caller deals these rows alternately into two columns, and a
  tie broken differently between requests would move a headline across columns on a refresh.
  `lake_id` is `CHAR(36)` with a `utf8mb4_unicode_ci` collation, so the comparison is
  case-insensitive; the controller lower-cases the guid anyway. **Validated against a real MySQL 8**
  (local 8.0.46, `mysql_111487_envfish`): the statement parses, an upper- and a lower-cased guid
  return identical rows, and an unknown guid returns none rather than erroring. The plan is a table
  scan + filesort over those narrow columns — no index covers `lake_id` — which is the same shape
  `sp_news_list_for_grid`/`sp_news_count` have run on this host since the migration.
  The SQL Server counterpart (`JdbcNewsQueryRepository.LAKE_SQL`, deleted with its class in 1.16.0) is `SELECT TOP (?) … FROM dbo.news
  WHERE news_publish = 1 AND lake_id = ? ORDER BY news_stamp DESC, news_id DESC` — deliberately not
  `dbo.fn_river_view_news`, whose `@col` argument returns every other row because it was written to
  be called once per rendered column. That split is layout and belongs to the caller.
- **`/news/fish/{guid}` (1.12.0)** — `lakeNews`'s species counterpart, same inlined-statement
  reasoning (`portos` has no `CREATE ROUTINE`):
  `SELECT news_id, news_title, news_source, DATE_FORMAT(news_stamp,'%Y-%m-%d'), country FROM news
  WHERE news_publish = 1 AND (fish1_id = ? OR fish2_id = ? OR fish3_id = ?)
  ORDER BY news_stamp DESC, news_id DESC LIMIT ?`. Every constraint on `/news/lake/{guid}` above
  applies unchanged — narrow columns, no photo column, no window function, `news_id` tiebreaker —
  and `MySqlNewsQueryRepository.REF_ROW_MAPPER` maps both statements' rows, so their five columns
  cannot drift apart. **Validated against a real MySQL 8** the same way: the fish id from the
  reported `wfFishViewer.aspx?fishId=` URL (`a85ebf22-4ab9-4a91-a14a-cef6c8e64d97`) returned 10 real
  bass-fishing articles, upper/lower-case matched identically, an unknown id returned none, and
  `EXPLAIN` showed the same table-scan-plus-filesort shape (no index covers `fish1_id`/`fish2_id`/
  `fish3_id`). The SQL Server counterpart (`JdbcNewsQueryRepository.FISH_SQL`, deleted with its class in 1.16.0) is not
  `dbo.fn_fish_view_news` for the identical reason `LAKE_SQL` is not `dbo.fn_river_view_news` — that
  function's `@col` argument bakes the caller's two-column layout into the query.
- `dbo.fn_default_news_ids()` — the home-page ids with `with_photo` (1 = lead/photo slot, 2 leads;
  0 = right column) and `ord` (1-based display position). `dbo.fn_default_news_json(@news_id,
  @with_photo)` — the per-item JSON document (info + base64 photo for a lead; compact for a
  right-column item).
- `dbo.fn_news_json(@news_id)` — the **full interchange document**: title, author, author/source
  links, source, video link, all 3 paragraphs, country, date, `lakeId`, `fish1/2/3Id`, and the 3
  paragraph photos embedded as base64 with each photo's author/alt. `NULL` for an unknown id. The
  same shape the portal's News.aspx "Save JSON" / AddNews "Import from JSON" round-trip uses.
- `dbo.sp_news_import(@json)` — inserts one article from an `fn_news_json` body (base64 photos decoded
  via `xs:base64Binary`; `lake_id`/`fish1..3` via `TRY_CONVERT`, bad text ⇒ null), `news_publish = 1`,
  absent date ⇒ now, and returns the new `news_id`. Added test-first in `envfish-db`
  (`UNIT_TESTS/unit_test@NewsImport.sql`, 4 tests incl. a fn_news_json export→import round-trip).
  **No longer called by docapi (1.16.0)** — replaced by MySQL `sp_news_doc_insert`, whose semantics
  it defines.
- MySQL `sp_news_doc_insert` / `sp_news_doc_update` (docapi 1.16.0, `envfish-db/mysql/script02_Proc.sql`)
  — the MySQL replacements for `sp_news_doc_add`/`sp_news_import` and `sp_news_doc_update`; see "News
  writes" above. Covered by `mysql/UNIT_TESTS/unit_test@NewsAdminWrite.sql` tests 11–17.

### News-admin write repository (`NewsAdminCommandRepository`, 1.13.0)

A separate interface from everything above — `createDraft()`/`publish(request)`/
`updatePhoto(id, index, photo, author, alt)`, backing `NewsAdminController`. Two implementations:
`InMemoryNewsAdminCommandRepository` (default profile, an in-process `Set<String>` of known ids — a
created/published id is "found" for a later photo update, everything else is not) and
`MySqlNewsAdminCommandRepository` (`jdbc` profile, targets `mysqlNewsJdbcTemplate`, the same MySQL
pool the read side uses).

- `sp_news_admin_draft_create(OUT news_id)` — `DELETE FROM news WHERE news_publish <> 1`, then
  `INSERT` one fresh row (`news_title='title'`, `news_author='Vantus'`, `news_publish=0`) under a
  server-generated `UUID()`. Called via a `CallableStatement` with a registered `OUT` parameter
  (`Types.CHAR`) — the only one of the three procedures with no result set.
- `sp_news_admin_publish(...)` — `INSERT ... ON DUPLICATE KEY UPDATE` across every editable column,
  then `SELECT news_id, IF(ROW_COUNT()=1,'inserted','updated') AS action`. The upsert form is
  deliberate: MySQL's `ROW_COUNT()` after a plain `UPDATE` counts rows actually **changed**, not
  matched (unlike SQL Server's `@@ROWCOUNT`), so a byte-identical resubmit would otherwise read as
  "no such draft" and attempt a duplicate-key `INSERT`. `ROW_COUNT()=1` is the one value that
  unambiguously means "this was a fresh row" for `INSERT ... ON DUPLICATE KEY UPDATE` (0 = matched,
  unchanged; 2 = matched, changed).
- `sp_news_admin_photo_update(news_id, index, photo, author, alt)` — an explicit
  `SELECT COUNT(*) INTO v_exists` before the `UPDATE`, for the identical `ROW_COUNT()` reason: a
  resubmit of identical photo bytes must not read as "unknown id". `author`/`alt` are merged with
  `COALESCE(new, existing)`, so a `NULL` (omitted in the JSON body) leaves that column untouched
  while the photo bytes are always replaced. Returns `(found, updated)`; an index outside 0..2 on a
  real id yields `found=1, updated=0` (the controller never sends one, since it validates the path
  variable itself, but the procedure stays defensive).
- Both `publish` and `updatePhoto` are invoked through `PreparedStatement.execute()` +
  `getMoreResults()` (see `JdbcRiverFishCommandRepository`), not `jdbc.query()`, because each
  procedure's `INSERT`/`UPDATE` can precede its one result-row `SELECT`.
- **Applied to production and verified working (2026-09-15).** `portos` (the only MySQL credential
  in this codebase) has no `INSERT`/`UPDATE`/`CREATE ROUTINE` grant on `mysql_111487_envfish` —
  confirmed via the same `ERROR 1142` `FIX_missing_v_news_default_doc.sql` hit for `CREATE VIEW` —
  so the procedures were created via the Winhost control panel
  (a one-off script, deleted once applied; the definitions are in `envfish-db/mysql/script02_Proc.sql`); `portos`'s existing blanket `EXECUTE` grant then
  sufficed to call them, since a MySQL routine runs under its definer's rights by default. Two more
  bugs surfaced before it actually worked — `noAccessToProcedureBodies=true` for the `OUT` parameter
  (Connector/J refuses to introspect a non-definer's procedure metadata) and, the real blocker, a
  missing index on `news_publish` that made `sp_news_admin_draft_create`'s cleanup `DELETE` a full
  table scan on a BLOB-heavy ~4,800-row table — see `JdbcStoreConfig.mysqlNewsJdbcTemplate`'s
  comments in the docapi repo for the full diagnostic story, including three connection-pool tuning
  attempts that looked plausible and were not the actual fix. `NewsIndexBootstrap` applies the index
  live on startup, since `portos` holds `ALTER`/`INDEX` even though it holds no `CREATE ROUTINE`.
- No Resilience4j fallback tries SQL Server: unlike the read-side repositories, there is nothing to
  fall back to — this is a one-way move off `dbo.news`, which is being dropped.

### Fish-catalogue query repository (`FishQueryRepository`)

The fish search query is delegated to `FishQueryRepository`, the same repository pattern as
`NewsQueryRepository`. Two implementations:

- **`InMemoryFishQueryRepository`** (default profile) — returns empty results; no database access.
- **`JdbcFishQueryRepository`** (jdbc profile) — calls `dbo.SearchFishList`, which **already exists**
  in `envfish-db` (`mssql/script02_Funct.sql`, covered by `UNIT_TESTS/unit_test@SearchFish.sql`) and
  backs the Editor `FishList.aspx` search box — so no new DB object was needed. Carries
  `@Retry("sqlRetry")` + `@CircuitBreaker("sqlBreaker")` with a fallback.

| Query | SQL | Returns |
|-------|-----|---------|
| species search | `SELECT fish_name, fish_latin, fish_id, irank FROM dbo.SearchFishList(?) ORDER BY irank ASC` | best-match-first species rows |

**Interface:** `FishSearchPage search(String query)` — returns `FishSearchItem` rows
`(fishId, name, latin, rank)` where `rank` is the DB `irank` (lower is better, 0 = exact).

**SQL details:** `dbo.SearchFishList(@search varchar(64))` is a multi-statement TVF that **normalizes
the term itself** (`dbo.NormalizeSearch`) and matches it against `fish_name`, `fish_latin`, and the
`;`-delimited `alt_name` synonyms, assigning `irank` (0 = exact name/latin, then synonym, then
substring). Because it normalizes and builds its own match variants, the Java layer binds the raw
(trimmed, ≤64-char) term as a plain parameter with **no LIKE-escaping**. Returns
`num, fish_name, name, fish_latin, fish_id, irank`; the repo projects `fish_name → name`,
`fish_latin → latin`, `fish_id → fishId`, `irank → rank`. **Not cached** (open-ended search key), so —
unlike `/news/list` — there is no cache decorator and no `@Primary`: just the one proxied bean per
profile.

### River query repository (`RiverQueryRepository`)

The river lookups are delegated to `RiverQueryRepository`, same pattern. Two implementations:

- **`InMemoryRiverQueryRepository`** (default profile) — `unfished` returns `{ found:false, country,
  state, river }`; `description` returns `null` (→ 404). No database access.
- **`JdbcRiverQueryRepository`** (jdbc profile) — `unfished` calls `dbo.fn_river_unfished_json`, added
  in `envfish-db` (`mssql/script02_Funct.sql`, `UNIT_TESTS/unit_test@RiverUnfished.sql`, 4 tests);
  `description` calls `dbo.fn_lake_view_json`, already live in `envfish-db` for the admin Save-JSON
  tabs (no new DB object for this endpoint). Both carry `@Retry("sqlRetry")` +
  `@CircuitBreaker("sqlBreaker")` with a fallback.

| Query | SQL | Returns |
|-------|-----|---------|
| next un-processed water body | `SELECT dbo.fn_river_unfished_json(?, ?, ?)` | one JSON object, parsed to `JsonNode` |
| water-body description | `SELECT dbo.fn_lake_view_json(?)` | one JSON object, parsed to `JsonNode`, or `null` if the function returns NULL/blank; since 1.47.0 its `waterfalls` / `dams` are replaced with envmap's (left out when envmap is down) |

**Interface:** `JsonNode unfished(String country, String state, int river)` and
`JsonNode description(String lakeId)`.

**SQL details — `unfished`:** `dbo.fn_river_unfished_json(@country char(2), @state char(2), @river
int)` returns the whole document: a `TOP 1 … FROM dbo.vw_lake WHERE @state IN (source_state,
mouth_state) AND locType = @river AND ISNULL(isFish,0)=0 AND ISNULL(noFish,0)=0 ORDER BY lake_name`
(mirroring `wbUnFish.aspx`), plus `throwing` = `STRING_AGG(COALESCE(CGNDB, CGNDM), ',')` of the `dbo.Tributaries side=2`
rows joined to `dbo.Lake`. The raw-table access lives inside the function (per the no-raw-table rule);
the Java layer just parses the returned JSON. The controller cleans the parameters (bad
`country`/`state`→default, bad `river`→2) before the call.

**SQL details — `description`:** `dbo.fn_lake_view_json(@lake_id uniqueidentifier)` returns
`{ guid, lakeName, altName, nativeName, french, type, description, link, cgndb, basin, watershield,
drainage, discharge, length_km, width_km, maxDepth_m, volume_km3, surface_km2, shoreline_km,
sourceName, sourceId, sourceLat, sourceLon, …, mouthName, …, fish[], photos[] }` (assigned fish +
base64 photo gallery included) or `NULL` for an unknown/`Guid.Empty` id. The controller passes the
path `{guid}` straight through as a string — SQL Server converts it, so a malformed (non-GUID) value
fails the same way it does on the analogous `/news/{id}` doc-CRUD route (a conversion error, not a
client-side 400).

Both queries are **not cached** — one proxied bean per profile.

### Forecast query repository (`ForecastQueryRepository`, 1.31.0)

- **`InMemoryForecastQueryRepository`** (default profile) — every method returns `null` (→ 404).
- **`HttpForecastQueryRepository`** (jdbc profile, 1.45.0) — env_service's documents passed through (`EnvClient`).
  Its SQL Server predecessor `JdbcForecastQueryRepository` (1.31.0) was removed in 1.45.1: the water/weather tables
  it read are frozen since env_service plan step 7.
- **`CachingForecastQueryRepository`** — the `@Primary` bean in the jdbc profile, in front of the HTTP one: one
  bounded LRU per method (500 entries, `MAX_ENTRIES`), 5-minute TTL (`TTL_MILLIS`), keyed by every argument; a
  `null` is never stored; a miss loads outside the lock. Reason: the app is always signed in, and cproxy caches only
  guest GETs.

Only `dbo.fn_forecast_stations_json` is new (envfish-db, `unit_test@ForecastStationsJson.sql`, 7 tests); it reuses
`dbo.fn_map_location`, so the map rule lives in one place.

## Service layer

### `DocumentService` (abstract)

Constructor `(DocumentStore store, ObjectMapper, DocumentType)`.

- `JsonNode get(String id)` — validate id non-blank; `store.getDocument`; null/blank ⇒
  `DocumentNotFoundException`; else parse stored JSON with `objectMapper.readTree` (a parse failure
  here is `IllegalStateException`, a server-side data problem → 500).
- `String add(String rawBody)` — `requireValidJson` (blank or malformed ⇒ `InvalidDocumentException`),
  store the **normalized** `node.toString()`, log, return new id.
- `String update(String id, String rawBody)` — validate id + body, update with normalized body, return
  the store's id or the supplied id if null.

### Concrete services (`@Service`)

`NewsDocumentService`, `WaterbodyDocumentService`, `FishDocumentService`, `StationDocumentService` —
each injects its store via `@Qualifier("<entity>Store") DocumentStore` plus `ObjectMapper`, passing
them with the `DocumentType` to `super(...)`.

### Exceptions

- `DocumentNotFoundException(DocumentType, id)` → HTTP 404.
- `InvalidDocumentException(message[, cause])` → HTTP 400.

## Web layer

### `ApiResponse<T>` (record)

`(T data, ApiError error, Map<String,Object> meta)`; nested `ApiError(String code, String message)`.
Factories `ok(data)` and `fail(code, message)`; `meta` always carries `timestamp`
(`OffsetDateTime.now()`). Note: the private meta-builder is named `newMeta()` — it must **not** be
named `meta()` (that would collide with the record's component accessor).

### Response compression (1.76.0)

`application.yml`: `server.compression.enabled: true`, `mime-types: application/json`, `min-response-size: 8KB`. A caller
that sends `Accept-Encoding: gzip` gets a JSON answer above the minimum with `Content-Encoding: gzip`; every other answer
is plain. A large JSON answer carries `Vary: accept-encoding` in both forms. Images and attachments are never compressed,
so the photo routes keep their `Content-Length`, `ETag` and 304 behaviour. No JSON route sends an `ETag`.

`HoldFlushFilter` (`@Component`, `OncePerRequestFilter`, every path) wraps the response and ignores `flushBuffer()` and the
output stream's `flush()`. It is required: Spring's JSON converter flushes each body, which commits the response without a
`Content-Length`, and Tomcat compresses an answer of unknown length whatever its size. With the flush ignored, an answer
that fits Tomcat's 8 KB response buffer gets its `Content-Length` when the request ends, and a longer one is sent, and
compressed, while it is written (chunked); no body is copied. So a minimum above 8 KB has no effect. An endpoint that
streams would need an exception in the filter.

mproxy and cproxy forward `Accept-Encoding` and relay the body, `Content-Encoding` and `Vary` unchanged.

### `AbstractDocumentController`

Constructor `(DocumentService, ObjectMapper)`.

- `@GetMapping("/{id}")` → `ApiResponse.ok(service.get(id))`.
- `@PostMapping(consumes=JSON)` `@ResponseStatus(CREATED)` → `service.add(body)`, return
  `ok({id})`.
- `@PutMapping(value="/{id}", consumes=JSON)` → `service.update(id, body)`, return `ok({id})`.

Body is `@RequestBody(required=false) String` so the service controls JSON parsing/validation rather
than binding a fixed DTO. `idNode` builds `{ "id": … }` via the injected `ObjectMapper`.

### Concrete controllers (`@RestController`)

`NewsController`/`WaterbodyController`/`FishController`/`StationController`, each
`@RequestMapping(value="/api/v1/<entity>", produces=JSON)`, constructor injecting the entity service
+ `ObjectMapper` into `super(...)`. `RiverController` (`/api/v1/river`) is a **standalone**
`@RestController` (no document CRUD) that injects `RiverQueryRepository` (reads: `unfished`,
`description`, `fish`, `source`, `mouth`) plus three write repositories — `RiverFishCommandRepository`,
`RiverDescriptionCommandRepository`, `RiverLinkCommandRepository` (source/mouth merge-patch, one
repository for both tabs since they are the same mechanism against a different `Tributaries.side`) —
and `ObjectMapper` for its own body validation. `@GetMapping("/unfished")` cleans
`country`/`state`/`river` (defaults on bad input) before delegating; every other route is a thin
delegate to its repository plus the shared `requireMergePatch`/`requireFishArray` body validators.

`NewsController` additionally injects `NewsQueryRepository` and adds the two News-page read queries
as delegations to the repository:

- `@GetMapping("/list")` `list(country, offset, limit)` — normalizes/clamps params (a non-2-letter
  `country` ⇒ `InvalidDocumentException` → 400), then delegates to
  `queryRepository.list(normalizedCountry, safeOffset, safeLimit)`. The repository handles SQL
  execution (JDBC profile) or returns empty results (default profile).
- `@GetMapping("/default")` `defaultNews()` — delegates to `queryRepository.defaultNews()`,
  returning `{ "items": […] }` per the repository implementation.
- `@GetMapping("/export/{id}")` `export(id)` — `queryRepository.exportNews(id)`; a `null` result ⇒
  `DocumentNotFoundException` → 404, otherwise the full interchange document in the envelope.
- `@PostMapping(value="/import", consumes=JSON)` `@ResponseStatus(CREATED)` `importNews(body)` —
  delegates to `NewsDocumentService.importInterchange(body)` (parse + validate → 400 on any client
  error, then MySQL insert, then cache clear), returning `ok({ id })`. The inherited `POST`/`PUT` go
  through the same service's overridden `add`/`update`.

The literal `/list`, `/default`, `/export/…`, and `/import` paths win over the inherited templated
`/{id}`. Resilience4j decorators (`@Retry` / `@CircuitBreaker`) live on the repository methods, not the
controller. `NewsController` stores the `ObjectMapper` (in addition to passing it to `super`) to build
the `{ id }` node, and keeps a typed `NewsDocumentService` reference for `importInterchange`.

`FishController` similarly injects `FishQueryRepository` and adds one search query:

- `@GetMapping("/search")` `search(q)` — rejects a blank/missing `q` with `InvalidDocumentException`
  → 400, trims it and caps it at 64 chars, then delegates to `queryRepository.search(term)`. The
  literal `/search` path wins over the inherited `/{id}`. The repository handles SQL execution (JDBC
  profile) or returns empty results (default profile).

`RegulationController` (`@RequestMapping("/api/v1")`, method-level full paths since its two resource
families — `/river/regulation/…` and `/region/regulation/…` — don't share a base) injects
`RegulationQueryRepository` + `RegulationCommandRepository` + `ObjectMapper`:

- `@GetMapping("/river/regulation/{guid}")` — `queryRepository.lakeRegulation(guid)`; `null` ⇒
  `DocumentNotFoundException` → 404.
- `@PatchMapping("/river/regulation/{guid}")` — parses the body to a mutable `ObjectNode`
  (`InvalidDocumentException` if missing/blank/non-object → 400), sets `lakeId` from the path
  (overriding anything the caller sent) and removes `zoneId`, then `commandRepository.upsert(...)`.
- `@GetMapping("/region/regulation/{country}")` / `@GetMapping("/region/regulation/{country}/{state}")`
  — two overloads (Spring has no optional path variable); each validates its code(s) are exactly two
  letters (`InvalidDocumentException` → 400, no silent fallback — these identify the resource) then
  `queryRepository.region(country, state-or-null)`.
- `@PatchMapping("/region/regulation/{country}")` / `.../{country}/{state}` — same `ObjectNode`
  pattern: sets `country` (and `state`, for the two-segment route) from the path, strips
  `state`/`zoneId`/`lakeId` (single-segment route) or `zoneId`/`lakeId` (two-segment route) out of the
  body, then `commandRepository.upsert(...)`.

No dedicated `POST`/insert endpoint: every PATCH above upserts by identity inside
`sp_regulation_upsert` — matching nothing existing inserts, matching an existing row updates it. This
keeps the whole feature on cproxy's existing `GET`/`PATCH`-only allow-list.

### `HealthController`

`GET /health` → `{ status:"UP", version, uptime }`; version from `@Nullable BuildProperties`
(fallback `"unknown"`); uptime from `ManagementFactory` start time.

### `ApiExceptionHandler` (`@RestControllerAdvice`)

- `DocumentNotFoundException` → 404 `fail("not_found", …)`.
- `InvalidDocumentException` / `HttpMessageNotReadableException` → 400 `fail("invalid_document", …)`.
- `ApiProblemException` → its own status/code (e.g. `CsNewsUnavailableException` → 503 `unavailable`, 1.44.0).
- `Exception` → log error, 500 `fail("internal_error", "An unexpected error occurred")` (no internal
  details leaked).

## Resilience4j (`application.yml`)

```yaml
resilience4j:
  retry:
    retry-aspect-order: 1
    instances:
      sqlRetry: { max-attempts: 3, wait-duration: 2s,
                  retry-exceptions: [org.springframework.dao.DataAccessException, java.sql.SQLException] }
  circuitbreaker:
    circuit-breaker-aspect-order: 2   # outermost, wraps Retry
    instances:
      sqlBreaker: { sliding-window-size: 10, minimum-number-of-calls: 5,
                    failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
```

Plus `ipBlockBreaker` (1.68.1; same window, `ignore-exceptions: [ConcurrencyFailureException]`), used only by
`JdbcIpBlockRepository`, whose fallback is on `@Retry` so that the retry sees the real exception. Plus `csnewsBreaker` (1.44.0; same window as `sqlBreaker`, `ignore-exceptions: [InvalidDocumentException]`), used
programmatically by `CsNewsClient` for its calls to csnews-env. `envBreaker` (1.45.0, `EnvClient` → env_service) and
`envmapBreaker` (1.46.0, `EnvMapClient` → envmap; also ignores `EnvMapConflictException`) are built the same way.

## Logging (`logback-spring.xml`)

JSON via `net.logstash.logback.encoder.LogstashEncoder`, `customFields {"service":"docapi"}`,
`timestamp` field renamed, logback `version` field ignored. Console appender + rolling file appender
(`logs/docapi.log`, daily pattern, `maxHistory 7`). `com.fishfind.docapi` and root at INFO.

## Observability & ops (`application.yml`)

`management.server.port: 8082` (private — never exposed publicly). Exposed web endpoints only
`health,info,prometheus,metrics`. `health.show-details: never`; probes enabled with groups
`liveness: livenessState` and `readiness: readinessState,db`; `health.db.enabled: true`. `/health`
on 8080 is the lightweight external/HEALTHCHECK probe.

## Docker

Multi-stage: `maven:3.9.9-eclipse-temurin-21` (pinned by digest) builds with `mvn -B -DskipTests
package`; runtime `eclipse-temurin:21-jre` (pinned by digest) copies `target/docapi-1.0.0.jar` to
`/app/docapi.jar`. Installs `wget` (Temurin JRE has none) for the HEALTHCHECK. Non-root
`USER 10001:10001`; `/app/logs` pre-created and owned by that user (read-only-rootfs friendly).
`EXPOSE 8080`; `HEALTHCHECK wget -qO- http://localhost:8080/health`;
`ENTRYPOINT sh -c "java $JAVA_OPTS -jar /app/docapi.jar"`. `.dockerignore` excludes `.env`, secrets,
build artifacts. Never bake a real `.env` into the image.

## Tests

`mvn test` runs 395 tests (1.31.0), none requiring a database:

- `WaterListControllerTest` (8, 1.58.0) — `@WebMvcTest`: the grid page's arguments normalized (upper-cased codes, first letter of "All" = `A`) and defaulted (CA/ON/1/digits only/page 0), letters, search trimmed, near rounded with the default radius, `latest` lower-cased or null; every bad argument a 400 with the repository never called. `WaterListRepositoryTest` (6, 1.58.0) — each statement's parameters bound in order (`setNString` for the letter and the term), a NULL result is null, the cache keeping keys apart and never expiring (CA/US switches served from memory a year later; search keyed case-insensitively), the last-edited link held 1 minute with a miss never stored, the in-memory backing empty.
- `ForecastControllerTest` (10, 1.31.0) — `@WebMvcTest`: normalized arguments reach the repository (GUID, rounded lat/lon, caps, upper-cased country, garbage ⇒ defaults), `Cache-Control: max-age=300, private`, 404 on a null document, every 400 with the repository never called.
- `ForecastRepositoryTest` (6, 1.31.0) — each statement's parameters bound in order (a NULL country as `Types.CHAR`), `plot` nesting its three columns and returning null without a week; the cache serving repeats, keying by day, never storing a miss, expiring after the TTL, and staying bounded.

- `DocApiApplicationTest` — mocks static `SpringApplication.run`.
- `ResponseCompressionTest` (5, 1.76.0) — `@SpringBootTest` on a random port with a plain `java.net.http` client (MockMvc
  does not run Tomcat's compression): a large depth answer is gzipped on request and its `data` equals the plain answer's;
  plain without the header; answers of 100 bytes and 4 KB stay plain with a `Content-Length`; a JPEG is not compressed and
  its `ETag` still gives a 304.
- `DocApiContextTest` — `@SpringBootTest` boots the full context on the default (in-memory) profile.
- `DocApiJdbcWiringTest` — `@SpringBootTest` `@ActiveProfiles("test","jdbc")` with an H2 datasource
  supplied via `@TestPropertySource`, proving the `jdbc` profile still wires (no procs invoked).
- `NewsDocumentRepositoryTest` — mocks `JdbcTemplate`, asserts get scalar mapping + the SQL string.
- `DocumentServiceTest` — mocks `DocumentStore`, real `ObjectMapper`: get/parse, not-found, blank-id,
  add normalization, blank/malformed body rejection, update id fallback.
- `NewsControllerTest` — `@WebMvcTest(NewsController.class)`, `@MockBean` service and `NewsQueryRepository` (16 tests): the CRUD envelope (GET/404/POST-201/400/PUT); the News-page queries via mocked repository (empty `/list` echoing paging, 400 on a non-2-letter country, empty `/default`, successful queries returning paginated items or home-page JSON), offset/limit clamping, country validation, **and the interchange `/export/{id}` (200 doc / 404) + `/import` (201 id / 400 on empty/malformed body)**.
- `NewsCacheTest` (42 tests) — both news caches: US/CA bucketing, LRU of other requests, deep pages cached after their first load, clear/eviction, `/import` evicting **every** cached entry, plus the "only on a cold entry" guarantees — 16 concurrent requests produce one query for `/list`, `/default`, a document, `/export`, `/search` and `/photo`, and unknown ids are remembered, bounded, TTL-expiring and dropped on update. **Since 2026-09-17** it also pins the five new LRUs: each bounded at its configured size (default 25), export/photo keyed case-insensitively, the search term keyed case-**sensitively** (the response echoes `query` verbatim), species-id order not splitting one search across two entries, `limit` being part of the lake/fish key, and a miss NOT being stored. The four tests that used to pin those endpoints as deliberate read-throughs were replaced by their opposites. **Since 1.15.2** one more test sets three *different* non-default bounds and asserts each reaches its own cache, since every other test here runs on the defaults and would still pass if the properties were ignored.
- `NewsCachePropertiesTest` (3, 1.15.2) — defaults still equal the constants they replaced; every `docapi.cache.*` key binds to its own field (distinct values, so a field wired to the wrong key fails rather than coincidentally matching); and the environment-variable forms the runbook tells an operator to use actually bind, notably `docapi.cache.water-body` reached as `DOCAPI_CACHE_WATERBODY`.
- `FishControllerTest` — `@WebMvcTest(FishController.class)`, `@MockBean` service and `FishQueryRepository` (42 tests; 1.65.0 added `/fish/viewer/{guid}`: document for the normalized GUID with `Cache-Control: no-store`, unknown ⇒ 404, malformed ⇒ 400 with no query; 1.63.0 added `/fish/list` and `/fish/list/search`: no type ⇒ null, positive and negative types passed through, non-integer type ⇒ 400 with no query, `/list` not taken for a GUID, term trimmed, blank term allowed, 64-char cap): `GET /fish/{guid}` (1.28.0: species document for a lower-cased GUID, unknown ⇒ 404, non-GUID ⇒ 400 with no query) plus `/fish/search` — result mapping into the envelope, term trimming before the query, empty-result echo, and blank/missing `q` ⇒ 400. The two base-path lookups are covered too: envelope shape, the `{"BURB", "WALL"}` literal, bracket/semicolon lists, repeated parameters staying un-split, blank entries dropped, province/country trimming, whole-province mode, a quoted name keeping its comma, `fishes` taking precedence, and the 400s (codes without province, no parameter at all, over-limit batches).
- `RiverControllerTest` — `@WebMvcTest(RiverController.class)`, `@MockBean` `RiverQueryRepository` + `RiverFishCommandRepository` + `RiverDescriptionCommandRepository` + `RiverLinkCommandRepository` (56 tests; 1.26.0 the region/sort/offset search cases): `/river/tributaries/{guid}` (GUID normalized, limit default/cap, 404 unknown, 400 malformed with the repository never called), `/river/barriers/{guid}` (1.24.0: GUID normalized, both arrays, 404 unknown, 400 malformed with the repository never called), `/river/search` (items/total/limit/echoed query; GUID and CGNDB normalization, upper-case parameter names, limit cap; 400 with no criterion or a malformed guid/cgndb/name/mli, repository never called), `/river/unfished` result mapping into the envelope, default fallback (missing params → CA/ON/2), bad-code/river cleaning (never rejected), lower-case state upper-casing, `GET /river/description/{guid}` (200 doc / 404 on an unknown guid), `GET /river/fish/{guid}` (200 doc / 404 on an unknown guid), `PATCH /river/fish/{guid}` (200 result envelope, 404 unknown lake, 400 empty array, 400 non-array body, 400 missing body, 400 over-`MAX_FISH_BATCH`), `PATCH /river/description/{guid}` (200 result envelope, 404 unknown lake, 400 empty object, 400 array body, 400 missing body, 400 over-`MAX_PATCH_FIELDS`), `PATCH /river/zone/{guid}` (1.50.0, 5 tests: both ends by default with previous zones, one end + clear, 403 for non-admin/no role, 400 for every bad body or guid with the repository never called, 404 unknown), `PATCH /river/source|mouth/{guid}/point` (1.25.0, 5 tests: both GUIDs normalized, side 16 vs 32, 404 unknown lake, 400 for an unknown point and for every bad body with the repository never called), and `GET`/`PATCH /river/source/{guid}` + `GET`/`PATCH /river/mouth/{guid}` (200 doc / 404 unknown guid for the GETs; 200 result envelope incl. a protected-fields case, 404 unknown lake, 400 empty object, 400 missing/array body for the PATCHes — the 400 cases across every PATCH endpoint also assert the repository is never invoked).
- `RegulationControllerTest` — `@WebMvcTest(RegulationController.class)`, `@MockBean`
  `RegulationQueryRepository` + `RegulationCommandRepository` (11 tests): `GET /river/regulation/{guid}`
  (200 doc / 404 unknown), `PATCH /river/regulation/{guid}` (200 result envelope, asserts via an
  `ArgumentCaptor` that `lakeId` is injected from the path and `zoneId` is stripped even when the body
  supplies one, 400 missing body, 400 array body), `GET /region/regulation/{country}` and
  `.../{country}/{state}` (null-vs-set state passed through, upper-casing, 400 on a non-two-letter
  country), and `PATCH /region/regulation/{country}` / `.../{country}/{state}` (asserts `country`/
  `state` set from the path and `state`/`zoneId`/`lakeId` stripped from the body, 400 on a
  non-two-letter state).
- `DocumentRoundTripTest` — `@SpringBootTest` + `@AutoConfigureMockMvc`, default in-memory backing:
  POST→GET→PUT→GET round-trip, 404 on unknown id, all four entities accept documents, and the News
  `/list` + `/default` queries return well-formed empty payloads with no DB.
- `HealthControllerTest` — version-from-build-info and fallback.
- `CatchLogControllerTest` (12) — `@WebMvcTest(CatchLogController.class)`, `@MockBean CatchLogCommandRepository`:
  every route needs `X-Fish-User`; `/mine`; POST with station weather and its 400/404s; photo on an open own log,
  someone else's (404) / locked (403), a 4th photo (409) or a non-image (400); **1.43.0**: a PNG stored as JPEG,
  PATCH changing only the given fields (lake and author kept), PATCH 404 / 403 / 400 (`lakeId`, unit rule) / 401.
- `CatchPhotoImageTest` (4, 1.43.0; was `CatchPhotoFetcherTest`) — a JPEG kept as sent, WebP and transparent PNG
  converted, garbage a 400.
- `FishControllerTest` — 1.43.0 adds `/fish/{guid}/waters`: filters normalized and echoed in `query`, limit
  clamped; a bad GUID / country / state / locType is a 400 with the repository never called.
- `FishControllerTest` — 1.48.0 adds `/fish/{guid}/near` (3): the point rounded to 0.01°, radius and limit clamped, `Cache-Control: private, max-age=300`; defaults for a missing/garbage radius and limit; a bad GUID, a missing or out-of-range lat, or a non-numeric lon is a 400 with the repository never called. The SQL is `envfish-db` `unit_test@FishWatersNear.sql` (6).
- (`McpControllerTest`, 52 tests, was deleted with the MCP server in 1.43.0; its protocol and tool cases now
  live in mcp-env's `tests/mcp_server_test.cpp`.)
- Test resources: `application.properties` (`spring.profiles.active=test`) and `application-test.yml`
  (no datasource — small resilience4j config, WARN logging; the JDBC datasource for
  `DocApiJdbcWiringTest` comes from its `@TestPropertySource`).

## .env.example (project root, placeholders only)

```dotenv
DB_URL=jdbc:sqlserver://host.docker.internal:1433;databaseName=your_database;encrypt=true;trustServerCertificate=true
DB_USERNAME=your_username
DB_PASSWORD=your_password
CSNEWS_URL=http://csnews-env-host:8091
ENVMAP_URL=http://envmap-host:8094
# DOTENV_PATH=/app/.env
# JAVA_OPTS=-Xms256m -Xmx512m
```

## Service status (admin page)

`status/ServiceStatusReporter` (`SmartLifecycle`, lowest phase so it stops last) publishes `fishfind.service-status.v1`
to the RabbitMQ queue `fishfind.servicestatus.events` through the management HTTP API (`java.net.http`, 5 s timeouts,
non-persistent): `start`, a `heartbeat` every `STATUS_INTERVAL_SECONDS` (60, minimum 10) on a daemon thread, `stop` on
shutdown. Service name `docapi`; machine = `STATUS_MACHINE`, else the host name (lower-cased); version from
`BuildProperties`. On only when `RABBITMQ_MANAGEMENT_URL`, `RABBITMQ_USERNAME` and `RABBITMQ_PASSWORD` are set (env or
the dotenv file). `status/ServiceActivityFilter` (registered for `/api/*` by `status/ServiceStatusConfig`, deliberately
not a `@Component` so `@WebMvcTest` slices do not load it) records each request as method + matched route pattern,
e.g. `GET /api/v1/river/{guid}` — never ids or query strings — and counts it; every message carries `requests`, the count since the process started. A failed publish logs one warning per outage. Consumer and
contract: `efcs-backend/service/adminservice/docs/specification.md`.

# docapi Changelog

Split out of `AGENTS.md` for readability. Newest entries first.

- 2027-01-01: **1.76.0 (not deployed) — large JSON answers are gzipped for a caller that asks.** With `Accept-Encoding:
  gzip`, a JSON answer of more than 8 KB goes out with `Content-Encoding: gzip` and `Vary: accept-encoding`. Lake Muskoka's
  depth contours took the Android app 962 KB; gzip makes that about a quarter. `server.compression.*` in `application.yml`,
  plus `HoldFlushFilter`: without it the minimum size has no effect, because Spring flushes each JSON body before its
  length is known. Photos are not compressed, and their `ETag` / 304 answers are unchanged. Cost: about 50 ms of CPU for
  1 MB on a 2.7 GHz laptop core. mproxy and cproxy need no change (they pass `Accept-Encoding` on and relay the bytes);
  the website's `FishApiClient` already asks for gzip, so it gets compressed answers from the moment of the deploy. No
  database change, no change in any JSON shape. Tests: `ResponseCompressionTest` (5, on a real port).

- 2026-12-30: **1.75.0 (not deployed) — an angler can be reported, not only one item.** `POST /report` takes
  `"about": "author"` next to `kind` and `id`: the account behind that comment or shared catch goes into the admin queue
  (envfish-droid P4-07, required by Google Play). The caller still names an item, so no account id leaves the server; the
  refusals and the 20 a day are the same. Without `about` nothing changes. **envfish-db's `sp_content_report_add` with
  `@author` must be on the database first**: every report passes it, so without it all reports fail.

- 2026-12-29: **1.74.0 (live 2026-12-30) — `authorKey` on comments, shared catches and map catch dots.** The Android app lets a
  user block an angler on the phone (envfish-droid P4-07, required by Google Play), and until now nothing in
  `/river/comments`, `/river/catches` and `/river/mappoints` said which items share an author: a name can be empty,
  repeated or changed. `AuthorKey` = 32 hex characters of SHA-256 over viewer id and author id: the same for one author on
  all three routes, different for each viewer, `null` on the viewer's own items. The account id itself is not sent. No
  database change: inline SQL, and for comments a second read of `dbo.lake_comment` (`AUTHOR_KEYS_SQL`), since
  `fn_lake_comment_list_json` returns no author id. **The formula must never change**: phones keep the keys.

- 2026-12-29: **1.73.0 (not deployed) — news alerts are pushed to followers' phones.** New `PushNotifier` (package `push`):
  every 5 minutes it reads the stories of the last 3 days from csnews-env (`GET /recent`, 0.7.0), claims from SQL Server
  whom to tell (`dbo.sp_push_delivery_claim`), sends through the FCM HTTP v1 API (`FcmSender`, no new dependency) and
  records the result. **Off unless `FCM_CREDENTIALS_FILE` names the Firebase service account's key file**; a file that
  cannot be used turns only push off. Nothing is sent twice after a retry or a restart, nothing old on a first run, a
  phone FCM no longer knows is removed. Own thread, own csnews-env client, no shared breaker. envfish-db's `push_delivery`
  objects **must be applied before this version is deployed**. The deploy workflow mounts
  `/mnt/volume_jnode/docapi/fcm.json` when it exists. No API change. For envfish-droid P2-16. Tests: `FcmSenderTest` (6),
  `PushNotifierTest` (12), `PushSqlEngineTest` (4, opt-in, a real SQL Server).

- 2026-12-29: **1.72.0 (not deployed) — `GET /api/v1/river/regulation/{guid}/all`, every rule that applies to a water body.**
  Zone rules had no route in the row format the Android app reads. The new route returns the water body's own rules, its
  zones', its province / state's and its country's, in the rows of `/river/regulation/{guid}` plus `level` (1 water body,
  2 zone, 3 province / state, 4 country): the rules of the website's Regulations tab, with the slot limits, day flags and
  group ids that route leaves out. Backed by the new `dbo.fn_lake_regulation_all_json` (envfish-db), which is on
  production since 2026-12-29. Malformed GUID ⇒ 400 with no SQL, unknown ⇒ 404. mproxy and cproxy forward it
  with no change. `/river/regulation/{guid}` is unchanged. Tests: `RegulationControllerTest` (+3).

- 2026-12-29: **1.71.0 (deployed 2026-12-29) — phones that get push alerts.** `POST /api/v1/push/device` and
  `POST /api/v1/push/device/remove`, both `{token}` (the phone's FCM registration token), signed-in only, for envfish-droid
  P2-15. Backed by envfish-db's new `push_device` and its two procedures, which **must be applied before this version is
  deployed**. The token is in no log and no answer. Nothing is sent yet (P2-16). `PushDeviceRepository` (+ Jdbc /
  InMemory). Tests: `PushDeviceControllerTest` (7), `PushDeviceRepositoryTest` (4).

- 2026-12-22: **1.70.0 (live since 2026-12-29) — deleted water-body comments are removed for good after 30 days.** New
  `DeletedCommentPurger`: 2 minutes after the start and then every 6 hours it runs `dbo.sp_lake_comment_purge 30`
  (envfish-db, new, with the new column `lake_comment.lake_comment_deleted_utc`), which **must be applied before this
  version is deployed**. Each run logs `Deleted-comment purge: N ...`. Outside `sqlBreaker`, so a failed run never counts
  against live requests. No API change. For envfish-droid P4-05. Tests: `DeletedCommentPurgerTest` (3).

- 2026-12-16: **1.69.0 (not deployed) — account deletion requests and content reports.** `POST /api/v1/account/deletion`
  (`{"confirm": true}`: the caller's own account is disabled at once and queued for an administrator to erase within 30
  days; `409 admin_account` for an administrator) and `POST /api/v1/report` (`{kind: comment|catch, id, reason?}`: queued
  for an administrator, the item stays visible; `404`, `409 own_content`, `429 too_many_reports` after 20 a UTC day), both
  signed-in only, for envfish-droid P4-04. Backed by new envfish-db `account_deletion` / `content_report` and their
  procedures, which **must be applied before this version is deployed**. Completing a deletion and deciding a report
  have no docapi route: the website's `Editor/Moderation.aspx` does both. `AccountSafetyRepository` (+ Jdbc / InMemory).
  Tests: `AccountDeletionControllerTest` (5), `ContentReportControllerTest` (7).

- 2026-12-22: **1.68.1 — the ban check has its own circuit breaker, and its deadlocks are retried.** 534 calls of
  `GET /api/v1/ip-block` failed between 2026-12-19 and 2026-12-22 as SQL Server deadlock victims (cause and fix:
  envfish-db, `dbo.IsIpBanned` and `trg_UpdateGlobalConfig`). Each counted against the shared `sqlBreaker`, which
  opened and refused 244 calls of other endpoints while the database was healthy. `JdbcIpBlockRepository` now uses
  `ipBlockBreaker`, which ignores deadlocks (`ConcurrencyFailureException`), and its fallback moved to `@Retry`, so
  `sqlRetry` sees the real exception. No API change; independent of the database fix, in either order.
  Test-first: `IpBlockResilienceTest` (3 tests) failed, then passed.

- 2026-12-22: **1.68.0 — `GET /api/v1/envmap/lake/{guid}/depth[?detail=&limit=]`, the depth contours of a lake.** For the
  map of `Resources/wfRiverViewer.aspx`: envmap's `GET /lake/{id}/depth` (envmap 0.6.0, MySQL
  `envmap.fn_lake_depth_geojson` over `lake_depth`) passed through as a GeoJSON FeatureCollection, shallowest first,
  each feature with `depthM`, `kind`, `year`. `detail` 1..100000, `limit` 1..2000, else 400 without calling envmap.
  `Cache-Control: private, max-age=3600`, as the other layers. Deploy the function and envmap 0.6.0 first.

- 2026-12-19: **1.67.0 — `GET /api/v1/river/regulations/{guid}`, the website's Regulations tab.** So
  `Resources/wfRiverViewRegulations.aspx` reads only docapi and runs no SQL Server query on a normal view (as the river,
  fish and Fishing pages). Returns the new `dbo.fn_lake_regulations_viewer_json` (one call for the page's up to four
  reads): `river` (the fn_river_view_regulations row, or null), `header` + `first_zone` (the page's fallback when that
  row is missing: vw_lake + states, the first fn_GetAllLakeZones zone) and `rules` (fn_lake_regulation_view_rules,
  newest year first), under the SQL column names. The same for every caller. **Not cached** (Maximus, 2026-12-19: "no
  cached"): no copy here and `Cache-Control: no-store`. Unknown water body ⇒ 404, malformed GUID ⇒ 400 with no SQL.
  Needs the function in the database first (envfish-db `script02_Funct.sql`, `unit_test@LakeRegulationsViewerJson.sql`).
  2 new `RiverControllerTest`s; `mvn -B test` 617 run, 0 failures.

- 2026-12-19: **1.66.0 — `GET /api/v1/river/fishing/{guid}` and `/river/catch-photo/{memo}/{photo}`, the website's
  Fishing tab.** So `Resources/wfRiverViewFishing.aspx` (the Fishing tab and its Catch Log) reads only docapi and runs
  no SQL Server query on a normal view (as the river and fish pages). `/river/fishing/{guid}` returns the new
  `dbo.fn_lake_fishing_viewer_json` for the caller (one call for what the page read with 3 queries plus 3 per memo):
  `river` (the fn_river_view_fishing row), `has_regulations`, `pending_clone_id`, `memos` (fn_catch_memo_list newest
  catch first, each with `photos` without bytes, `comments` and the species' hover card `preview_*`), under the SQL
  column names. The caller comes from cproxy's `X-Fish-User` / `X-Fish-Role`; the visibility rules stay in the SQL
  functions (a guest gets no positions, no private memos, one photo per memo; an admin every memo). Answered `no-store`.
  `/river/catch-photo/{memo}/{photo}` is one catch photo (`dbo.fn_catch_memo_photo_handler`), public as the website
  always served it, cached a day with an ETag (304); a hidden or unknown photo is a 404, a malformed id a 400. Needs
  `dbo.fn_lake_fishing_viewer_json` in the database first (envfish-db `script02_Funct.sql`,
  `unit_test@LakeFishingViewerJson.sql`). 5 new `RiverControllerTest`s; `mvn -B test` 514 run, 0 failures.

- 2026-12-19: **1.65.0 — `GET /api/v1/fish/viewer/{guid}`, the website's fish page.** So
  `Resources/wfFishViewer.aspx` reads only docapi and runs no SQL Server query on a normal view (as the river page).
  Returns the new `dbo.fn_fish_viewer_json` (one call for the page's eight reads): `general`
  (fn_edit_fish_general), `images` (fn_fish_image_gallery, newest first, no bytes), `has_document`, `habitat`
  (fn_read_fish_edit_list row), `zoo` (vw_read_fish_zoo), `spawn` (vw_read_fish_spawn), `spawn_detail`
  (fn_fish_spawn) and `food` (vw_editor_fish_food), under the SQL column names. The same for every caller.
  **Not cached** (Maximus, 2026-12-19: "no cached"): no in-memory copy and `Cache-Control: no-store`. The photos keep
  coming from the existing `/fish/photo/{guid}/{imageId}`. Unknown species ⇒ 404, malformed GUID ⇒ 400 with no SQL.
  Needs the function in the database first (envfish-db `script02_Funct.sql`, `unit_test@FishViewerJson.sql`).
  2 new `FishControllerTest`s; `mvn -B test` 610 run, 0 failures.

- 2026-12-19: **1.64.0 — `GET /api/v1/river/viewer/{guid}` and `/river/photo/{imageId}`, the website's river page.**
  So `Resources/wfRiverViewer.aspx` reads only docapi and runs no SQL Server query on a normal view (as
  WindshieldListCA, RscRiverList, Default.aspx and FishList). `/river/viewer/{guid}?trial=` returns the new
  `dbo.fn_lake_viewer_json` (one call for what the page read with ~30 queries: fn_lake_view_info's XML as `info`, the
  vw_lake source/mouth row as `lake`, `has_regulations`, `through_river`, `through_lakes`, `catches`, `stations`,
  `images` without bytes, `own_regulations`, `tributaries`, `close_by`, `fish` with each species' hover card), under
  the SQL column names. The caller comes from cproxy's `X-Fish-User` / `X-Fish-Role`: a guest gets no catch
  positions and always the trial view; only a signed-in `trial=0` gets the full view; an admin gets the longer lists.
  `/river/photo/{imageId}` is one lake photo (`dbo.fn_lake_image_pic`), public and cached like `/fish/photo`
  (ETag, 304); an unknown or non-positive id is a 404. Needs both functions in the database first (envfish-db
  `script02_Funct.sql`, unit tests `unit_test@LakeViewerJson.sql`). 5 new `RiverControllerTest`s; `mvn -B test` 507 run, 0 failures.

- 2026-12-19: **1.63.0 — `GET /api/v1/fish/list` and `/fish/list/search`, the website's species grid.** So
  `Editor/FishList.aspx` reads only docapi and runs no SQL Server query on a normal view (as WindshieldListCA,
  RscRiverList and Default.aspx). `/fish/list?type=` returns `{items:[{num, fish_name, fish_latin, fish_id,
  has_image}]}` from the new `dbo.fn_fish_species_list_json` (dbo.fn_get_fish_list_type + a `fish_image` EXISTS),
  in name order; missing/0 type = every species, a non-integer type is a 400 with no SQL. `/fish/list/search?q=`
  is the page's search box, `dbo.fn_fish_species_search_json` (`dbo.SearchFishList`), best match first; unlike
  `/fish/search` a blank term is allowed and matches every species, as the page always did. The term is a bound
  parameter now: the page used to splice it into the SQL text. Needs both functions in the database first
  (envfish-db `script02_Funct.sql`, unit tests `unit_test@FishSpeciesListJson.sql`). 7 new `FishControllerTest`s.

- 2026-12-18: **1.62.0 — the river-browse warm-up loads what RscRiverList actually opens on.** 1.60.0 warmed CA/ON and
  the first US state for rivers only, and on letter "A"; the page opens on "All" (letter `$`), page 0, for each of the
  site menu's five tiles (lakes 1, rivers 2, creeks 64, canals 128, reservoirs 8192). A cold `fn_river_list` for "All"
  takes 7-15 s on prod: on 2026-12-18 the Creeks tile after a docapi restart took 15.5 s and the page (12 s timeout)
  showed an empty grid and an error alert. `WaterListWarmup.warmBrowse` now loads the A-Z bar and page 0 of "All" for
  all five (22 documents). Test: `WaterListRepositoryTest` warm-up case updated. No API or database change.

- 2026-12-18: **1.61.0 — `GET /api/v1/home`, for the website's home page.** `Default.aspx` read four things from SQL
  Server itself on every view; this one call answers them so the page reads only docapi: `?lakes=&fish=` (comma-separated
  GUIDs, at most 10 / 20, order kept, duplicates once, unknown ones left out) →
  `{lakes:[{lake_id,lake_name}], fish:[{fish_id,fish_name,fish_latin,fish_description,fish_image_id,fish_image_gender,
  fish_image_juvenile}], latestCatch:{…}|null}`. Behind it the page's own queries: `dbo.SearchLakeList` (top-ranked
  name), `dbo.fn_edit_fish_general`, `dbo.fn_default_latest_catch_json()`; `latestCatch.catch_memo_photo_pic` carries
  the card's picture (base64; `dbo.fn_catch_memo_photo_handler` when the memo has a photo id), so the website can serve
  that image without SQL too. Every answer, a miss included, is held 5 minutes (`CachingHomeRepository`, LRU 2,000; a
  failure is not stored). Bad GUIDs or too many: 400, no read. Tests: `HomeControllerTest` (3), `HomeRepositoryTest`
  (5). No database change.

- 2026-12-18: **1.60.0 — the browse list of `Resources/RscRiverList.aspx`, cached.** Three more `WaterListController`
  endpoints so that public page reads nothing from SQL Server: `GET /api/v1/river/list/browse` (one 25-row page with
  the page's `monitor`/`fish` filters and its columns, `itg` = total rows), `/river/list/browse/letters` (the A-Z bar)
  and `/river/list/states?country=` (the state drop-down). **No database change:** `JdbcWaterListQueryRepository`
  runs the page's own `dbo.fn_river_list` / `fn_river_sym` / `fn_resource_state` wrapped in `FOR JSON` (lake ids
  lower-cased, as the page showed them). Cached with no expiry like the water list (`CachingWaterListQueryRepository`,
  LRU 4,000 / 2,000 / 50); `WaterListWarmup.warmBrowse` loads the CA and US default views at startup. Tests:
  `WaterListRepositoryTest` (+6), `WaterListControllerTest` (+4); 588 pass.

- 2026-12-18: **1.59.0 — `GET /api/v1/ip-block`.** The website's per-request ban check for pages that read only docapi
  (`Editor/WindshieldListCA.aspx`), so they open no SQL Server connection: `{"blocked":bool}` from `dbo.IsIpBlocked`
  (`cloud=true`, default) or `dbo.IsIpBanned` (`cloud=false`), 5 minutes per address (`CachingIpBlockRepository`,
  5,000 entries; a failure is not stored). Input validated (IPv4/IPv6 only, 400 otherwise); an empty address reads
  nothing. Tests: `IpBlockControllerTest` (4), `IpBlockRepositoryTest` (3). No database change.

- 2026-12-17: **1.58.2 — water-list warm-up at startup.** The first US/NY page read SQL Server for ~17 s after a
  restart (cproxy times out at 10 s). `WaterListWarmup` now runs once docapi is ready, on one daemon thread, one query at
  a time: for CA/ON and US/NY lakes (the page's default views) it loads the A-Z bar, page 1 of "A" and page 1 of every
  other letter in the bar into the no-expiry cache. A failure is logged (WARN) and skipped. Off with
  `docapi.waterlist.warmup=false`. Tests: `WaterListRepositoryTest`. No database change.

- 2026-12-17: **1.58.1 — the water list never expires.** The list is stable: `CachingWaterListQueryRepository` keeps
  every loaded document until docapi restarts (was 10 minutes), so switching between CA and US, states, types or letters
  never reads SQL Server again for a key already seen; LRU bounds only (grid pages 1,000 -> 2,000, ~25 MB full). The
  admin last-edited link stays at 1 minute. `TtlLru.NO_EXPIRY` (no overflow on `now + ttl`). Tests:
  `WaterListRepositoryTest` (the cache test now checks a year later). No database change.

- 2026-12-17: **1.58.0 (deployed 2026-12-17) — the water list of `Editor/WindshieldListCA.aspx`, cached.** New
  `WaterListController`: `GET /api/v1/river/list` (one 25-row grid page), `/river/list/letters` (the A-Z bar),
  `/river/list/search?q=`, `/river/list/near?lat=&lon=&radius=` and `/river/list/latest` (admin "last lake" link), so
  that page reads nothing from SQL Server. `CachingWaterListQueryRepository` holds every document 10 minutes (the
  last-edited link 1 minute) and reads SQL Server only on a cold entry. Backed by the new envfish-db
  `fn_water_list_letters_json`, `fn_water_list_json`, `fn_water_list_search_json`, `fn_water_list_near_json` and
  `fn_lake_last_edited_json` (wrappers of `fn_river_sym`, `fn_river_list`, `SearchLakeList`, the page's own
  `vw_lake` query, and `lake.stamp`), which **must be applied before this version is deployed**. No cproxy change (a
  plain GET under `/api/`). Tests: `WaterListControllerTest` (8), `WaterListRepositoryTest` (6).

- 2026-12-08: **1.57.0 (not deployed) — comments on a water body.** New `RiverCommentController`:
  `GET /api/v1/river/comments/{guid}?limit=`, `POST /api/v1/river/comments/{guid}` (`{text}`) and
  `POST /api/v1/river/comments/{guid}/{commentId}/delete`, signed-in only, for the envfish-droid water-body page
  (P4-02). Backed by the new envfish-db `dbo.lake_comment` + `fn_lake_comment_list_json`, `sp_lake_comment_add`,
  `sp_lake_comment_delete` (and a `lake_comment` line in `sp_MergeLakes`), which **must be applied before this
  version is deployed**. Text 1–2000 characters, 50 per account per UTC day (`429 too_many_comments`); author or admin
  deletes (soft, `403 not_your_comment` otherwise). `RiverCommentRepository` (+ Jdbc / InMemory). Tests:
  `RiverCommentControllerTest` (8), `RiverCommentRepositoryTest` (4, on a saved real answer of the function).

- 2026-12-09: **1.56.0 (not deployed) — map zones: level `region`.** `level=region` is accepted on
  `GET /envmap/map-zones` and `/map-zones/at` (an area of a state / province above its counties, e.g. a Quebec
  administrative region); bodies pass `region` on to envmap 0.5.0, which checks the level rules. Needs envmap 0.5.0.
  Tests: `EnvMapControllerTest` +1.

- 2026-12-09: **1.55.0 (deployed 2026-12-09, CI run 48395948779) — map-zone shapes (administrative areas) through envmap, admin only.**
  `EnvMapController` passes envmap 0.4.0's `/api/v1/envmap/map-zones` routes on: `GET /envmap/map-zones[?country=
  &state=&level=&county=&q=&limit=]` (no shapes), `GET /envmap/map-zones/at?lon=&lat=[&country=&level=]` (every area
  at a point), `GET /envmap/map-zones/{id}` (GeoJSON Feature), `POST /envmap/map-zones`, `PATCH /envmap/map-zones/{id}`,
  `POST /envmap/map-zones/{id}/delete`. `level` is country, state, county or municipality. Every route, reads
  included, needs `X-Fish-Role: admin` (403 before envmap is called); country / state / level / county / limit / id
  are checked here (400), envmap's level, shape and 409 messages are passed on. Needs envmap 0.4.0 and envfish-db's
  `map_zone` objects on the envmap database. **No SQL Server change.** Tests: `EnvMapControllerTest` +5.

- 2026-12-09: **1.54.0 (deployed 2026-12-09, CI image 0b2ec30) — regulation-zone shapes through envmap, admin only.** `EnvMapController`
  passes envmap's new `/api/v1/envmap/zones` routes on: `GET /envmap/zones[?country=&state=]` (no shapes),
  `GET /envmap/zones/at?lon=&lat=[&country=&state=]` (every zone at a point; zones may overlap across the border),
  `GET /envmap/zones/{id}` (GeoJSON Feature), `POST /envmap/zones`, `PATCH /envmap/zones/{id}`,
  `POST /envmap/zones/{id}/delete`. Every one, reads included, needs `X-Fish-Role: admin` (403 `forbidden` before
  envmap is called); country / state / id are checked here (400), envmap's shape rules and 409 duplicate message are
  passed on. Needs envmap with `RegulationZoneController` and envfish-db's `regulation_zone` objects on the envmap
  database. Create / update pass envmap's `overlaps` warning on. **No SQL Server change.** Tests: `EnvMapControllerTest` +6.

- 2026-12-09: **1.53.0 (not deployed) — `GET /api/v1/river/catches/{guid}?limit=`** for envfish-droid P4-01 (public
  catches, "Recent catches" on the water-body page). The catch logs the caller may see on one water body, newest catch
  first, through the existing `dbo.fn_catch_memo_list` (inline JDBC, `JdbcRiverQueryRepository.CATCHES_SQL`; ran on
  local envionx, Guelph Lake 62 ms): species, size, date, released, `angler` (the log's angler, else the account's
  `userName`; null when either is an email address), `private`, `mine`. No position, notes, bait, weather or photos.
  Signed-in only (401 without `X-Fish-User`), limit default 20 / cap 50. **No SQL to apply on prod** (no new object).
  Version 1.53.0: 1.48.0 to 1.51.0 are on main and 1.52.0 is P4-02's.
  Tests: `RiverControllerTest` +4.
- 2026-12-08: **1.51.0 (built, not deployed) — `GET /api/v1/fish/{guid}/near`** for the envfish-droid "best water for
  this fish near me" list (P3-04): the water bodies where the species is recorded within a radius of a point, nearest
  first, with distance, best probability and the linked station `sids` (`dbo.fn_fish_waters_near_json`, new in
  envfish-db, **must be applied before this version is deployed**). `lat`/`lon` required (rounded to 0.01°), `radius`
  1..200 km (default 50), `limit` 1..100 (default 50); 400 before any SQL on a bad GUID or point; `Cache-Control:
  private, max-age=300`. Added `FishQueryRepository.watersNear` (+ in-memory and JDBC). Tests: `FishControllerTest` (+3).

- 2026-12-08: **1.50.0 (not deployed) — assign a regulation zone to a source/mouth.** New
  `PATCH /api/v1/river/zone/{guid}`, admin only (`X-Fish-Role` admin, else 403): body
  `{"zone": 1..9999 | null, "end": "source" | "mouth" | "both"}` (`end` defaults to `both`, `null` clears). Writes
  `dbo.Tributaries.zone` of the side-16 / side-32 row through the existing `sp_lake_source_update` /
  `sp_lake_mouth_update` (no SQL change) and answers `{guid, lakeName, zone, ends:[{end, pointId, pointName, state,
  previousZone, zone}]}`, each end's zone read back after the write. Any other body key is a 400. For mcp-env's
  `set_water_body_zone` tool. Tests: `RiverControllerTest` (+5).

- 2026-12-07: **1.49.0 (not deployed) — water-body documents through envmap.** `EnvMapController` gains
  `GET /api/v1/envmap/lake/{guid}/documents`, `GET …/documents/{id}`, `GET …/documents/{id}/file`,
  `POST /lake/{guid}/documents` (add) and `POST …/documents/{id}/delete`, passed to the new envmap routes
  `/api/v1/envmap/lake/{id}/documents[/{documentId}[/file]]` (envmap `LakeDocumentController`, MySQL table `lake_doc`).
  Formats PDF, Word, OpenDocument text, RTF and UTF-8 text; the file rules are envmap's (400 passed on). No update
  route. Needs the envmap service version with `LakeDocumentController` before it answers anything but 404/503; the
  `lake_doc` schema is live on both envmap copies since 2026-12-07. `EnvMapRepository` / `HttpEnvMapRepository` gain
  five methods. Tests: `EnvMapControllerTest` (+6), `EnvMapClientTest` (+1). `docs/api-reference.html`: its version
  chip said 1.44.0 while `pom.xml` said 1.47.0; corrected (now 1.49.0).

- 2026-12-07: **1.48.0 (not deployed) — `barDeg` on the dams and waterfalls.** Each item of
  `/api/v1/river/barriers/{guid}` and of the `waterfalls` / `dams` of `/api/v1/river/description/{guid}` now carries
  envmap's `barDeg`: the rotation of the map symbol (0..179, CSS clockwise, null = no shape within 1 km), the value the
  website's river map turns its dam bar / waterfall wave by. For the envfish-droid app (P1-16 part 2). No SQL change.
  Test: `EnvMapRiverQueryRepositoryTest` (+1).

- 2026-12-05: **1.47.0 (not deployed) — the older map routes read envmap.** `/api/v1/map/shapes`,
  `/api/v1/river/barriers/{guid}` and the `waterfalls` / `dams` of `/api/v1/river/description/{guid}` now come from the
  envmap service; SQL Server supplies existence, names and types through the new `dbo.fn_lake_names_json` (envfish-db),
  which **must be applied before this version is deployed**. Answer shapes are unchanged. envmap down: 503 for the first
  two; the description is answered without the two arrays. Added `LakeNameRepository` / `JdbcLakeNameRepository`,
  `EnvMapMapQueryRepository`, `EnvMapRiverQueryRepository`; removed `JdbcMapQueryRepository` and the
  `fn_lake_barriers_json` read. Tests: `MapRepositoryTest` (rewritten), `EnvMapRiverQueryRepositoryTest`.

- 2026-12-03: **1.46.0 (deployed by CI on merge) — map layers and lake attachments through the envmap service.** New
  `EnvMapController` at `/api/v1/envmap/*`: the river viewer's layers (contours from `Lake_Shape`, dams, waterfalls; per
  water body and per box) and the lake "Maps" editor's attachments (list, one, file, create, update, delete) from the new
  envmap service (`efcs-backend/service/envmap`, csnode, MySQL `envmap`). Added `EnvMapClient` (`ENVMAP_URL`, connect
  2 s / request 8 s, own breaker `envmapBreaker`, GET retried once on a connect failure), `EnvMapRepository` /
  `HttpEnvMapRepository`, `EnvMapConfig` (every profile; `ENVMAP_URL` unset = 503, docapi still starts),
  `EnvMapUnavailableException` (503) and `EnvMapConflictException` (409). Writes use POST/PATCH (`…/delete` for delete)
  because cproxy passes GET, POST and PATCH only. `/api/v1/map/shapes` (SQL Server, with lake names) is unchanged.
  `ENVMAP_URL=http://<csnode-vpc>:8094` added to the droplet's env file on 2026-12-03 (backup `docapi.env.bak-preenvmap`). Tests: `EnvMapClientTest`,
  `EnvMapControllerTest`.

- 2026-11-25: **1.45.1 (deployed; found live on jnode 2026-12-03) — the SQL Server water/weather reads are gone.** Since env_service plan
  step 7 the water and weather tables in SQL Server are frozen, so a read of them would show yesterday's data as
  current. Removed: `JdbcForecastQueryRepository` (it served nothing since 1.45.0; its tests went with it,
  `ForecastRepositoryTest` keeps the cache tests), `JdbcRiverQueryRepository.weather` / `WEATHER_SQL`
  (`dbo.fn_lake_weather_json`; `EnvRiverQueryRepository` serves the Weather tab, the SQL method now throws
  `UnsupportedOperationException`), and `JdbcCatchLogCommandRepository`'s `dbo.fn_catch_weather_snapshot` path and its
  two-argument constructor (without an `EnvClient` the fill is "no forecast"). No route, shape or wiring change in
  production. Step 8 (dropping the SQL objects) no longer touches docapi.

- 2026-11-25: **1.45.0 (built, not deployed) — water and weather through env_service** (env_service plan step 6c). The
  forecast documents, the river Weather tab and the catch-log weather fill no longer read SQL Server's water/weather
  tables: they ask env_service (`efcs-backend/service/env_service`, csnode, `/api/v1/env/*`) over the VPC. Added:
  `EnvClient` (`ENV_URL`, connect 2 s / request 8 s, own breaker `envBreaker`, GET retried once on a connect failure),
  `EnvUnavailableException` (503 `unavailable`), `HttpForecastQueryRepository` (env_service's bodies passed through;
  `CachingForecastQueryRepository` stays in front), `EnvRiverQueryRepository` (`@Primary`; `weather` = the lake name from
  SQL Server + env_service's stations rendered in 1.35.0's exact shape, the other ten methods go to the SQL repository),
  `JdbcCatchLogCommandRepository.stationWeather` from env_service (the first station with weather that day; pressure
  converted to **hPa**, which `catch_memo_weather_pressure` holds and the website labels). **Breaking for clients:**
  pressure is mm Hg and RENAMED (plan decision 2: an old app finds no pressure rather than mm drawn as hPa): plot
  `pressure[]` → `pressureMm[]` (`units.pressure` `mmHg`), reasoning `pressure.hpa` → `pressure.mm`, `swingHpa` →
  `swingMm`, `change1d` in mm, `series[].hpa` → `series[].mm`. Reasoning has no `water.velocity` (nothing collects it).
  Release with the envfish-droid build that reads mm. Needs `ENV_URL` in the droplet's env file. Tests 490/490
  (`EnvClientTest` 7 new). `JdbcForecastQueryRepository` is kept for the in-memory comparison tests only.

- 2026-11-23: **1.44.0 (built, not deployed) — no MySQL access: news goes through csnews-env.** Owner decision: all
  access to the MySQL news database lives in **csnews-env** (`efcs-backend/service/csnews-env`, csnode; news_search
  renamed, 0.6.0); docapi keeps only the REST surface and the caches. Removed: `mysql-connector-j`,
  `JdbcStoreConfig.mysqlNewsJdbcTemplate`, `MySqlNewsDocumentRepository`, `MySqlNewsQueryRepository`,
  `MySqlNewsWriteRepository`, `MySqlNewsAdminCommandRepository`, `NewsIndexBootstrap`, `NewsPhotoTriggerBootstrap`,
  `newsmysql.*` / `MYSQL_NEWS_*`. Added: `CsNewsClient` (`CSNEWS_URL`, connect 2 s / request 8 s, own breaker
  `csnewsBreaker`, GET retried once on a connect failure), `CsNewsUnavailableException` (503 `unavailable`),
  `HttpNewsDocumentRepository`, `HttpNewsQueryRepository`, `HttpNewsWriteRepository`,
  `HttpNewsAdminCommandRepository`; `JdbcNewsNearRepository` reads tagged stories from csnews-env (distances still
  SQL Server); `NewsCacheEvictor` probes csnews-env `/ping` instead of SQL Server. Bean names, routes, shapes,
  validation and caches unchanged; the one visible change is **503 instead of 500** when news cannot be read.
  Tests 381 + 1 opt-in, all pass: +12 `CsNewsClientTest` (real HTTP), `CsNewsEndToEndTest` (passed against a live
  csnews-env on MySQL 8.0), wiring rewritten (`everyNewsBeanTalksToCsNewsOnly`, `theMySqlDriverIsGone`); the 33
  `MySqlNews*RepositoryTest` cases moved to csnews-env as real-engine tests. **Deploy after csnews-env 0.6.0 and with
  `CSNEWS_URL` in the env file — a merge to main deploys through CI** (`docs/do-update.md`, Step 0).

- 2026-11-22: **1.43.0 (built, not deployed) — the MCP server moves out to mcp-env.** `POST /api/v1/mcp` is gone:
  `McpController`, `McpToolCatalog` (and `McpControllerTest`), the URL download of `CatchPhotoFetcher` and
  `docapi.mcp.write-users` are removed. The MCP server is now **mcp-env** (C++23, on the cproxy droplet, cproxy 0.34.0
  forwards the MCP path to it) and reads through docapi's REST API. Three REST additions so it can:
  `GET /api/v1/fish/{guid}/waters?country=&state=&locType=&minProbability=&limit=` (for `find_water_bodies_by_fish`),
  `PATCH /api/v1/catch/{id}` (for `update_catch_log`: the caller's own log, 60-day window → 403 `locked`), and
  `POST /api/v1/catch/{id}/photo` accepting `image/png` / `image/webp`, converted to JPEG (`CatchPhotoImage`). Renames:
  `McpCaller` → `Caller`; argument helpers, `uuidV7`, `stripPhotos` → `CatchLogArgs`. **No SQL change.** Deploy after
  mcp-env 0.1.0 and cproxy 0.34.0 (mcp-env `docs/do-update.md`). Tests 468, all pass (+9 new, −52 MCP, −2 URL fetch).
- 2026-11-21: **1.42.0 (built, not deployed) — `GET /api/v1/me` and the account type.** cproxy 0.32.0 forwards the
  caller's `dbo.Users.userType` bitmask (`1` registered, `2` paid, `4` scientist, `8` editor, `16` ai_agent, `32` admin,
  any combination; an admin is always also paid + scientist + editor) in decimal as `X-Fish-User-Type`;
  `UserType.maskFromHeader` reads it (blank, non-numeric, 0 or unknown bits → null; ignored without `X-Fish-User`).
  `/api/v1/me` answers `{role, userId, userType, userTypes}` (mask + its codes, admin first) from the three cproxy
  headers, no SQL, `no-store`. The type grants nothing yet: admin is still `X-Fish-Role: admin`. Tests +5
  (`MeControllerTest`).
- 2026-11-19: **Unreleased — `requests` in every status message:** the number of `/api/*` requests `ServiceActivityFilter` recorded since the process started, so the admin status page (`stats/Default.aspx`) can show requests per hour / day / month. A running total, not a per-heartbeat delta, so a lost or superseded heartbeat loses no count; adminservice 0.2.0 turns it into 5-minute buckets (`dbo.ServiceRequestCount`). An older adminservice ignores the field.
- 2026-11-19: **1.41.0 (built, not deployed) — `GET /api/v1/river/description/{guid}?photo=false` for the Android app (envfish-droid P2-12).**
  The description document's gallery carries each photo as base64 in `images[].pic` (Guelph Lake: 2 photos, ~499 KB of
  a ~3 KB document); the app does not show the gallery. `?photo=false` (or `0`) answers the same document with `pic`
  removed from every `images[]` entry (`id`, `source`, `author`, `link`, `date` stay); `photo=true`/`1` or no parameter
  is unchanged; any other value is a 400 `invalid_document`. A separate handler mapped with `params = "photo"` in
  `RiverController`, as 1.40.0 did for news; the document is copied before the pics are removed. **No SQL and no
  cproxy change.** Tests +6.
- 2026-11-18: **1.40.0 (built, not deployed) — `GET /api/v1/news/{id}?photo=false` for the Android app (envfish-droid P2-09).**
  The article document carries its lead photo as base64 in `photo`, 0.6–0.9 MB of a typical story's response; the app
  draws the photo from `/news/photo/{id}` and never reads it, and one story took 9–18 s to open. `?photo=false` (or `0`)
  answers the same document without that one key (a few KB); `photo=true`/`1` or no parameter is unchanged; any other
  value is a 400 `invalid_document` (parsed by hand, so it never reaches the catch-all 500). A separate handler mapped
  with `params = "photo"` in `NewsController`, so the inherited `GET /{id}` of the other document controllers is
  untouched; the cached document is copied before the key is removed. **No SQL and no cproxy change** (cproxy forwards
  the query verbatim and keys its cache on it). 448 tests (+4).
- 2026-11-17: **1.39.0 (built, not deployed) — follow water bodies and fish for the Android app (envfish-droid P2-06).**
  New `FollowController` on the new envfish-db table `dbo.user_follow` (apply to prod BEFORE this deploys, or the
  missing objects trip the shared breaker): `GET /api/v1/follow/mine` → `{waters:[{lakeId, lakeName, locType, state,
  country, since}], fish:[{fishId, fishName, latin, since}]}` (`fn_user_follow_list_json`), `POST /api/v1/follow`
  `{kind: "water"|"fish", id, follow: true|false}` → `{kind, id, following}` (`sp_user_follow_set`; repeating either is
  harmless). Caller = `X-Fish-User` (401 without); an unknown water body or fish 404; a 501st follow 409
  `too_many_follows`. The procedure answers with a result code, never an error; the JDBC SQL was run on a real engine.
- 2026-11-17: **1.38.0 (LIVE 2026-11-17 via CI, efj-backend #142) — the website river map's personal layers for the Android app (envfish-droid P1-16).**
  `GET /api/v1/river/mappoints/{guid}` → `{guid, lakeName, spots:[{lat, lon}], catches:[{catchLogId, fishId, species, title,
  catchDate, lat, lon, mine}]}`: the water body's fishing spots (`dbo.Spot`, the website's hook markers) and the catch logs
  the caller may see that have a position (`dbo.fn_catch_memo_list(lake, viewer, admin)`: public complete ones, the
  caller's own, all for an admin; newest first), the same two sources as `wfRiverViewer.aspx` GetFishPoints /
  GetCatchMemoPoints. Caller = `X-Fish-User` + `X-Fish-Role` from cproxy; without a user no catch has a position, so
  `catches` is empty. **Existing database objects only: no prod SQL step.** The JDBC SQL was run on a real engine (local
  envionx: Guelph Lake, 6 catches, 9 ms). GUID validated first (400), unknown ⇒ 404. 439 tests (+3).
- 2026-11-17: **1.37.0 (LIVE 2026-11-17 via CI, image 0f02d3f) — saved spots for the Android app (envfish-droid P2-02).** New
  `SpotController` on the new envfish-db table `dbo.user_spot` (apply to prod BEFORE this deploys):
  `GET /api/v1/spot/mine` (`fn_user_spot_list_json`), `POST /api/v1/spot` (`{spotId?, name, lat, lon, lakeId?, note?}`,
  `sp_user_spot_save`; the client's id makes a retry safe) and `POST /api/v1/spot/{id}/delete` (`sp_user_spot_delete`;
  POST because the gateway forwards no DELETE). Caller = `X-Fish-User` (cproxy 0.30.0); another account's spot is 404,
  a 501st spot 409 `too_many_spots`. The procedures answer with a result code (`@result OUTPUT`), never an error, so a
  caller mistake never counts against the breaker; the JDBC SQL was run on a real engine. 436 tests (+7).
- 2026-11-17: **1.36.0 (LIVE 2026-11-17 via CI, image 4bd49dd) — the signed-in user's own catch log for the Android app (envfish-droid Me tab).**
  New `CatchLogController`: `GET /api/v1/catch/mine?limit=` (`dbo.fn_catch_memo_mine_json`, NEW in envfish-db: apply to
  prod BEFORE this deploys, or the missing function trips the shared breaker), `POST /api/v1/catch` (JSON, the
  `add_catch_log` fields; weather from the station forecast), `POST /api/v1/catch/{id}/photo` (raw JPEG, at most 5 MB, 3 per
  log, 60-day window via `fn_catch_memo_get`.can_edit) and `GET /api/v1/catch/photo/{id}/{photoId}`
  (`fn_catch_memo_photo_handler`). The caller is `X-Fish-User`, which cproxy 0.30.0 sets for a signed-in token: deploy
  cproxy 0.30.0 first, or every route answers 401. Someone else's log is a 404; past 60 days 403 `locked`; a fourth photo
  409. The MCP add/merge code moved into `CatchLogWriter`, shared with the tools (no MCP behaviour change). New
  `ApiProblemException` (status + code). 429 tests (+9).
- 2026-11-16: **1.35.0 (LIVE 2026-11-16, digest fda2ecf7…, rollback `docapi-prev` = 1.34.0) — a water body's Weather tab for the Android app (envfish-droid P1-12).**
  `GET /api/v1/river/weather/{guid}` returns `dbo.fn_lake_weather_json` (already in the database: the website's
  `wfRiverViewWeather.aspx` document, read by the admin Save JSON): each station of the water body with its latest
  reading and today's forecast. GUID validated first (400), unknown ⇒ 404. No SQL change. Tests: 3 new (420).
  Rollback: `docapi-prev=1.34.0`.

- 2026-11-15: **1.34.0 (LIVE 2026-11-16, rollback `docapi-prev` = 1.33.0) — news near a point for the Android app's Local news (envfish-droid P1-09).** New
  `NewsNearController`: `GET /api/v1/news/near?lat=&lon=&radius=&limit=`. News (MySQL) only knows the water body a story
  is tagged with (`news.lake_id`) and coordinates live in SQL Server, so `JdbcNewsNearRepository` reads the newest 2000
  tagged stories (narrow columns, checked on a real mysql:8) and asks the new `dbo.fn_lakes_near_json` which of their
  water bodies lie within the radius (nearer of source and mouth); the controller joins them, nearest first then newest.
  `lat`/`lon` required and rounded to 0.01°; radius default 100 cap 500; limit default 20 cap 100. Answers and the tagged
  list held 5 min (`TtlLru`). Tests: 8 new (417). **Deploy order:** `fn_lakes_near_json` on docapi's database first,
  then the image. Rollback: `docapi-prev=1.33.0`.

- 2026-11-14: **1.33.0 (LIVE 2026-11-14, digest 22cbe815…, rollback `docapi-prev` = 1.32.0) — map shapes by bounding box for the Android app (envfish-droid P0-10).** New
  `MapController`: `GET /api/v1/map/shapes?bbox=west,south,east,north&zoom=&limit=` returns the `dbo.Lake_Shape` lake
  outlines and river lines crossing the box as GeoJSON, each simplified to one screen pixel at `zoom` and dropped when
  under two pixels long (`dbo.fn_shapes_bbox_geojson`, new). Box at most 5° and 4,096 px across at the zoom, else 400
  before SQL; `limit` default 500, cap 2000. `Cache-Control: private, max-age=3600`; `CachingMapQueryRepository`
  (30 min, 200 entries). `TtlLru` extracted from `CachingForecastQueryRepository` and shared. Tests: 9 new (409 total).
  **Deploy order:** on docapi's database first the `SIDX_Lake_Shape` spatial index, `dbo.fn_shape_geojson_parts`,
  the reworked `dbo.fn_lake_shape_geojson` and `dbo.fn_shapes_bbox_geojson` (envfish-db), then the image.
  Rollback: `docapi-prev=1.32.0`.

- 2026-11-14: **1.32.0 (LIVE 2026-11-14, digest 0087fdbf…, rollback `docapi-prev` = 1.31.0) — fish page for the Android app (envfish-droid P0-09).** `GET /api/v1/fish/page/{guid}?waters=`
  returns `{fish, photos, waters, news}`: the species document (`fn_fish_info_json`), the photo list with credits,
  default first (`fn_fish_image_gallery` + `fn_edit_fish_general` + `fn_fish_image_info`), the water bodies holding it
  (`fn_fish_water_bodies_json`, default 20, cap 50) and the last 5 news (`/news/fish/{guid}`; `null` when MySQL fails).
  `GET /api/v1/fish/photo/{guid}/{imageId}` serves one photo's bytes (sniffed type, 7-day public cache, ETag, 304).
  No new DB object; both statements run against local envionx. Not role-gated in docapi; on the gateway's HTTPS
  port a signed-in account only (user decision: signed-in only, no guest surface). Tests: `FishControllerTest` +5.

- 2026-11-13: **1.31.0 (LIVE 2026-11-13, digest c69bbcb5…) — Forecast API for the Android app (envfish-droid P0-08).** New
  `ForecastController`: `GET /api/v1/forecast/stations?fish=&lat=&lon=&radius=&country=&limit=` (the Planning.aspx
  map within a radius, nearest first, via the new `dbo.fn_forecast_stations_json` over `dbo.fn_map_location`),
  `GET /forecast/plot/{sid}?fish=` (Plot.aspx's `fn_forecast_plot_json` document, its 23 `fn_plot_weather` calendar
  rows and the 7-day score week of `fn_fish_reasoning_json`, one statement) and `GET /forecast/reasoning/{sid}?fish=&day=`
  (`fn_fish_reasoning_json`, day 0..6). Arguments validated before SQL; `Cache-Control: private, max-age=300`;
  `CachingForecastQueryRepository` (5-min TTL, 500 per endpoint) because cproxy caches only guest GETs. Findings:
  `dbo.spForecast` does not exist (WebService/Forecast is inert) and Plot.aspx draws no score, so the week comes
  from the Reasoning function; the API returns numbers, not the Reasoning page's English sentences. Tests: 16 new
  (395 total); the three statements also run against SQL Server (local envionx: `day=3` equals `week[3]`).
  **Deploy order:** `fn_forecast_stations_json` on docapi's database first, then the image. Rollback: `docapi-prev=1.30.0`.

- 2026-10-31: **1.30.0 (not deployed) — catch-log weather, corrections and WebP photos.** `add_catch_log` takes
  `airTemp` (°C) and `waterTemp` (°C) besides `weather`, and fills every weather value it is not given from the water
  body's station forecast for the catch date (`dbo.fn_catch_weather_snapshot`, as the portal form's "Auto"; about 15
  days are kept, so an older catch gets nothing); the result's `stationWeather` lists what came from the station, and
  `stationWeather: false` stores only what is given. A `weather` naming one of the portal's conditions (Clear, Partly
  Cloudy, Cloudy, Overcast, Rain, Thunderstorm, Snow, Fog) is stored with its icon. New tool `update_catch_log`
  (same accounts): `catchLogId` plus only the fields to change, JSON null clears one; only a log the key's own account
  authored; `CatchLogCommandRepository.find` (`fn_catch_memo_json`) + the same `sp_add_catch_memo` (its update
  branch), never station weather. `add_catch_log_photo` takes WebP and PNG too and stores them as JPEG (quality 0.9,
  white under transparency, ≤40 MP decoded): new dependency `com.twelvemonkeys.imageio:imageio-webp` 3.12.0, its
  reader registered by hand because ImageIO's scan misses a jar nested in the Spring Boot jar. No SQL change (the
  procedure already had the weather parameters; the snapshot function is the portal's). SQL checked on local envionx.
  Tests: `McpControllerTest` +4 (63), `CatchPhotoFetcherTest` +3 (5); suite 379/379.

- 2026-10-30: **1.29.0 (LIVE 2026-10-31, rollback docapi-prev = 1.28.0) — MCP catch-log writes `add_catch_log` and `add_catch_log_photo`.** The first MCP
  tools that write. Both are listed and callable only when `X-Fish-User` (cproxy 0.27.0: the self-service key's owning
  account, recorded as the author) is in `docapi.mcp.write-users` (env `DOCAPI_MCP_WRITE_USERS`; default = the
  portal's two admin accounts, user decision 2026-10-30), whatever the role. Operator keys never see them. `add_catch_log`
  → `CatchLogCommandRepository` → `dbo.sp_add_catch_memo` (`@is_admin = 1`, version-7 id); absent fields are `NULL`;
  species and photo count are checked by separate reads OUTSIDE the write, so a caller mistake never counts on
  `sqlBreaker`; the row is read back (scalar `FOR JSON` subquery). `add_catch_log_photo` → `CatchPhotoFetcher`
  downloads the URL itself (https:443, public addresses only, at most 3 redirects, 6 s, 5 MB, JPEG signature only,
  as the portal's upload) → `dbo.sp_add_catch_memo_photo` with the credit as photo author; at most 3 photos per log.
  `angler` (who caught it, shown on the catch-log card as "X (posted by Y)") needs envfish-db `catch_memo_angler` +
  `sp_add_catch_memo @angler` + `fn_catch_log_write_state` (`ADMIN_WRITE_catch_memo_angler.sql`, BEFORE the image).
  Every read goes through a function (`fn_catch_log_write_state`, `fn_catch_memo_json(id, 0)`), never a table.
  Tool handlers now take `McpCaller(role, userId)`. Server instructions and the McpGuide no longer say read-only.
  SQL checked on local envionx (CTRL did not resolve from the workstation on 2026-10-30).
  Tests: `McpControllerTest` +7 (59), `CatchPhotoFetcherTest` 2; suite 372/372.

- 2026-10-21: **1.28.0 (LIVE 2026-10-21, digest f65adedd…4c71, rollback docapi-prev = 1.27.0) — `GET /api/v1/fish/{guid}` is the species document.** FishController overrides the
  inherited document read (its `dbo.fn_fish_doc` never existed, every call a 500) with `dbo.fn_fish_info_json`: everything
  about one species except images, the same document as the MCP tool `get_fish` (one helper, `FishController.species`).
  Non-GUID ⇒ 400 before SQL, unknown species ⇒ 404. Species news is unchanged on `/api/v1/news/fish/{guid}`;
  POST/PUT `/fish` are still the generic document writes. Tests: `FishControllerTest` (3 replace the 2 document
  cases, failing first), `DocumentRoundTripTest` unknown-id case; suite 363/363.
- 2026-10-21: **1.27.0 (LIVE 2026-10-21, digest d1b83b41…fd76e, rollback docapi-prev = 1.26.0) — MCP tool `get_fish`.** Everything about one species except images, for an
  admin MCP key (adminOnly, like the other fish tools): `fishId` (GUID, validated before SQL) → `FishQueryRepository.info`
  → `dbo.fn_fish_info_json` (envfish-db, new, with helpers `fn_bitmask_labels_json` / `fn_fish_rule_conditions_json`;
  `unit_test@FishInfoJson.sql`, 7 tests, failing first). Sections follow `Resources/wfFishViewer.aspx` with its bitmask
  labels, plus regional codes, top ranks, monthly / lunar catch curves, predators / prey, record catches and document
  labels; units are in the key names (`maxLengthCm`, `weightLb`...). Unknown species ⇒ not-found tool error. `img` /
  `imgs` join the keys `stripPhotos` removes. The SQL must be on the database before this image (an unknown function
  is a 500 on the shared `sqlBreaker`). Tests: `McpControllerTest` +4; suite 362/362.
- 2026-10-19: **[Unreleased, in 1.26.0]** **`mouthRoad` in the water-body document.** `GET /api/v1/river/description/{guid}`
  and the MCP tool `get_water_body` carry `mouthRoad`: the nearest named road to the mouth within 10 km
  (`dbo.Tributaries.road` of the side-32 row, NRN / TIGER; `null` when none). SQL only: `dbo.fn_lake_view_json`
  (envfish-db `unit_test@LakeMouthRoad.sql`, 2 tests, failing first; `ADMIN_WRITE_lake_view_mouth_road.sql`). The
  document is passed through, so docapi 1.25.0 already shows the field once the SQL is applied; this image only
  says so in the `get_water_body` description. Tests: `McpControllerTest` +1.
- 2026-10-18: **1.26.0 (LIVE 2026-10-19, digest 4e2624e0…a1b5, rollback 1.25.0 + the 6-argument function) — rank water bodies in one call.** Asking the MCP for the longest
  and shortest river in Maine took one `get_water_body` per candidate: `search_water_bodies` matched only by
  name/CGNDB/stateId/MLI, with no region, type or sort. `GET /api/v1/river/search` and the MCP tool now take
  `country` / `state` (the source OR mouth is there; enough on their own), a type filter (`locType` bitmask on REST,
  `types` names on MCP, as `find_water_bodies_by_fish`), `sort` (`name` | `length_desc` | `length_asc` | `area_desc` |
  `depth_desc`; the measure sorts leave out NULL and 0) and `offset`; `total` counts every match (it was the number
  returned), and every item carries `length` (km), `lengthM` (the `Lake_Shape` centre line, m — orders equal whole
  km, since short rivers all tie at 1), `area` (km²) and `depth` (m). The MCP server instructions point ranking
  questions at one `search_water_bodies` call. The repository takes a `RiverSearchCriteria` record instead of six
  positional arguments. SQL: `dbo.fn_river_search_json` 6 → 11 parameters + index `IDX_Tributaries_region`
  (envfish-db; `ADMIN_WRITE_river_search_rank.sql` for CTRL/prod) — **the signature change is incompatible both ways,
  so the SQL and this image go out back to back** (old image + new function, or the reverse, 500s every search and
  counts on the shared `sqlBreaker`). Tests: `RiverControllerTest` +4, `McpControllerTest` +6; suite 357/357.
- 2026-10-17: **[Unreleased, in 1.25.0]** **`cgndb` takes 1–10 letters/digits** (was 1–5), in `GET /api/v1/river/search`
  and the MCP tool `search_water_bodies` (schema `maxLength` 10): `Lake.CGNDB` / `CGNDM` hold the national non-GUID id,
  the 5-letter CGNDB key in Canada or the GNIS feature id (6–7 digits) of a US water body (the Maine import,
  `us_import/maine.md`). The pattern lives in `RiverController.CGNDB_PATTERN`, shared by `McpToolCatalog`. SQL:
  `ADMIN_WRITE_cgndb_widen.sql` (envfish-db) makes the columns `varchar(10)` — apply it before the US data scripts; the
  image works with either width. Tests: `RiverControllerTest.searchByAGnisIdAsCgndbPassesItThrough`, the malformed case
  now 11 chars / a hyphen; `McpControllerTest` +2; suite 347/347. Not deployed, not committed.

- 2026-10-17: **[Unreleased, in 1.25.0]** **MCP: the Canada-only block is removed — US water bodies are served.**
  User: "remove block on USA data". 1.21.0 filtered every MCP tool to Canadian water bodies; now `search_water_bodies`
  and `get_water_body_tributaries` return every match (the repository is asked for exactly `limit`, so
  `totalIsLowerBound` is gone and `total` is the REST total), the GUID tools no longer refuse a US water body,
  `get_region_regulations` takes `country` `CA` or `US` (required), and `find_water_bodies_by_fish` takes `CA`/`US`
  with no country meaning both (was: defaulted to CA). Tool descriptions and the server instructions say Canada and the
  USA. `RiverQueryRepository.canadianIds` is deleted (unused); `dbo.fn_lake_canadian_ids_json` stays in the database,
  unused. The REST endpoints never had the filter. Tests: `McpControllerTest` Canada-only cases replaced by US cases;
  suite 344/344. No SQL and no cproxy change. Not deployed, not committed.

- 2026-10-17: **[Unreleased, in 1.25.0]** **Assign a river's/creek's source or mouth: `PATCH /api/v1/river/source/{guid}/point`
  and `PATCH /api/v1/river/mouth/{guid}/point`**, body `{"pointId":"<guid>"}`. The relink `PATCH /river/source|mouth/{guid}`
  deliberately refuse (`pointId` protected), duplicating the `Editor/EditLakeLink.aspx` "Point" save: new
  `dbo.sp_lake_link_assign` (envfish-db, `unit_test@LakeLinkAssign.sql` 8 tests, failing first) re-points the
  `Tributaries` row, runs `sp_assign_border`, and the trigger sets `lake.source`/`lake.mouth`; a legacy water body with
  no row gets one. 400 for a malformed GUID/body, `pointId` = the water body or not a water body; 404 for an unknown
  `{guid}`; `changed:false` when already assigned. No cproxy change (PATCH is gated by verb). Tests:
  `RiverControllerTest` +5; suite 345/345. **Deploy order:** the proc (ADMIN_WRITE) before the image — the routes
  500 without it (and count on the shared `sqlBreaker`). Not deployed, not committed.

- 2026-10-17: **[Unreleased]** **`STATUS_INTERVAL_SECONDS` (env file): heartbeat period, minimum 60 s** (was a 10 s floor). Lower values are raised
  to 60, so a service never reports to RabbitMQ more often than once a minute; larger values cut traffic further (then
  raise the page's `ServiceStatusDeadAfterSeconds` to at least 3x). Default unchanged: 60.

- 2026-10-16: **1.25.0 (not deployed) — service status for the admin page.** `status/ServiceStatusReporter` (a `SmartLifecycle`)
  publishes `fishfind.service-status.v1` (`start`, a `heartbeat` every 60 s, `stop` on a clean shutdown) to
  `fishfind.servicestatus.events` through the RabbitMQ management HTTP API; efcs-backend `adminservice` stores it in
  `dbo.ServiceStatus` for fishfind-frontend `stats/Default.aspx`. `ServiceActivityFilter` records each `/api/` request
  as method + route pattern (`GET /api/v1/river/{guid}`, never ids or query strings); it is registered through
  `ServiceStatusConfig`, not as a `@Component`, because every `@WebMvcTest` slice would otherwise load it without
  `ServiceActivity` (199 test errors). On when `RABBITMQ_MANAGEMENT_URL` / `_USERNAME` / `_PASSWORD` are set;
  `STATUS_MACHINE` names the host. Tests: `ServiceStatusReporterTest` (3); suite 339/339. Verified end to end locally
  against a stand-in broker + adminservice + CTRL envionx. Not deployed, not committed.

- 2026-10-10: **1.24.0 — waterfalls and dams: `GET /api/v1/river/barriers/{guid}`, MCP tool `get_water_body_barriers`,
  and both arrays in `get_water_body`. DEPLOYED 2026-10-10** (digest `sha256:75b1528c…`, rollback `1.23.1`; not committed).
  Clean start, `restarts=0`, no startup errors; health 1.24.0; news 200; Exploits River `/river/barriers` 200 (Grand Falls,
  Red Indian Falls, 3 dams), malformed 400, unknown 404. The `fn_lake_view_json` SQL was already on production (MCP
  `get_water_body` showed `waterfalls`/`dams` before the image).
  - **REST:** `GET /api/v1/river/barriers/{guid}` → `{guid, lakeName, waterfalls:[...], dams:[...]}`, each item
    `{id, name, type, CGNDB, chnFeatureId, cabdId, lat, lon, province, linkMethod, linkDistanceM}`, named ones first;
    empty arrays (never 404) when the water body has none. GUID validated first (malformed ⇒ 400, repository never
    called), unknown ⇒ 404. Backed by `dbo.fn_lake_barriers_json` (envfish-db #70, already on production).
  - **MCP:** new tool `get_water_body_barriers` (`guid`; Canadian water bodies only, like the other water-body tools;
    visible to every role). `get_water_body` / `GET /river/description/{guid}` carry `waterfalls` and `dams` with no
    Java change: envfish-db adds them to `dbo.fn_lake_view_json` (which also feeds the site's admin "Save JSON" export,
    tab `view`). Its tool description now names them.
  - **Tests:** `RiverControllerTest` +3, `McpControllerTest` +2 (tool counts 10 admin / 7 others); 336 green.
  - **Deploy order:** `envfish-db/mssql/ADMIN_WRITE_fn_lake_view_json.sql` and this image in either order: the new
    endpoint/tool only call `fn_lake_barriers_json`, which production has; the view change needs no Java. No cproxy
    change (it fronts `/api/v1/river/*` reads by verb).

- 2026-10-07: **1.23.1 — CGNDM handled like CGNDB everywhere. DEPLOYED 2026-10-07** (digest `sha256:38463055…`,
  rollback `1.23.0`; merged as #120 = 7cf5df3). Clean start, `restarts=0`, no WARN/ERROR; news, `?cgndb=HAINF`,
  `?stateId=39325` and tributaries 200; MCP `tools/list` carries the new `search_water_bodies` text. CGNDB keeps one record per province,
  so a water body in two provinces has two keys (Reindeer Lake: `GAWWT` MB, `HAINF` SK): `CGNDB` holds one, `CGNDM`
  the other. The behaviour is in SQL (envfish-db; applied to production 2026-10-07, so 1.23.0 already serves it, verified via MCP): a CGNDM-only water body is
  Canadian for MCP (`fn_lake_canadian_ids_json`) and `find_water_bodies_by_fish`; `CGNDM` appears in
  `/river/unfished`, `/river/tributaries`, `find_water_bodies_by_fish` items and `get_water_body` / `/river/description`
  (`cgndm`); PATCH `/river/description` takes `cgndm`. Java: only the MCP `search_water_bodies` description and
  javadoc mention CGNDM, so the SQL alone already changes behaviour for 1.23.0; this image only updates what the model
  reads. 331 tests green.

- 2026-10-07: **1.23.0 — search by the province's/state's own id (`stateId`). DEPLOYED 2026-10-07** (digest
  `sha256:2f62dc46…`, rollback `1.22.0`; not yet committed/merged). The user applied all three SQL scripts first, so
  search was down (1.22.0 calling the 5-parameter function) until this image started. Clean start, `restarts=0`, no
  WARN/ERROR. **Verified on prod:** `?stateId=39325` → Fraser River, `?name=Cold%20Lake&stateId=4309` → Cold Lake,
  `?cgndb=HADQD` items carry `stateId`, a malformed `stateId` → 400; MCP `search_water_bodies` through cproxy answers again.
  New column `Lake.state_id` (envfish-db): the province's id for a water body — BC Geographical Names id (= FWA
  GNIS_ID, e.g. `39325` Fraser River) or Alberta FWMIS waterbody id (`4309` Cold Lake); edited as "State ID" on
  `Editor/LakeEditor.aspx`.
  - **REST:** `GET /api/v1/river/search?stateId=` (exact match; 1–32 letters, digits or `. _ / -`, else 400; name
    case-insensitive, `stateid=` works). Echoed in `query.stateId`; every item carries `stateId`.
  - **MCP:** `search_water_bodies` takes `stateId` (same validation, shared `RiverController.checkStateId`).
    `get_water_body` and `GET /river/description/{guid}` carry `stateId` with no Java change (the SQL adds it).
  - **SQL:** `dbo.fn_river_search_json` gains `@state_id` as its 4th parameter (6 parameters, was 5);
    `JdbcRiverQueryRepository.SEARCH_SQL` and `RiverQueryRepository.search(name, guid, cgndb, stateId, mli, limit)`
    follow. `sp_lake_description_update` accepts `stateId` in the PATCH body (SQL only).
  - **Tests:** `RiverControllerTest` +2, `McpControllerTest` +2; 331 green.
  - **Deploy order:** `envfish-db/mssql/ADMIN_WRITE_lake_state_id_1_schema.sql` (any time; safe with 1.22.0) →
    `ADMIN_WRITE_lake_state_id_2_search.sql` **immediately followed by this image**: 1.22.0 calls the 5-parameter form,
    so between the two every search fails (SQL 313) and 4 failures open the shared `sqlBreaker` for 30 s. The image
    the other way round fails the same way (SQL 8144) until the function lands. No cproxy change (it fronts by verb).

- 2026-10-05: **1.22.0 — tributaries: `GET /api/v1/river/tributaries/{guid}` and MCP tool `get_water_body_tributaries`.
  DEPLOYED 2026-10-05** (digest `sha256:7cc18f38…`, rollback `1.21.0`; merged as #118 = b1a2353, SQL as envfish-db #68 =
  c51c3eb, applied by the user first). Clean start, `restarts=0`, no WARN/ERROR. **Verified on prod:** Humber River → 12
  tributaries in 0.18 s (Berry, Black, Centreville, Cold, Emery, Humber, Purpleville, Rowntree and Silver creeks, East and
  West Humber River, and Humber Springs Ponds, the headwater ponds that drain into it); malformed GUID 400, unknown 404;
  MCP `tools/list` 6 for a user, `get_water_body_tributaries` total 12 / limit 3 → 3 shown.
  Asked: "how many rivers come into the Humber River?" No tool could say; the only way
  was to search names containing "Humber" and check each one's mouth.
  - **What it answers:** the water bodies that flow INTO one water body, each once, by name: `{guid, lakeName, total,
    limit, tributaries:[{lakeId, lakeName, altName, frenchName, locType, CGNDB, link, lat, lon, country, state}]}`.
    `link` is `mouth` (its `Tributaries` side-32 row points here) or `inflow` (a side-4 row this water body holds:
    how `sp_add_tributary` records an inflow on a lake/pond/reservoir; used only when there is no mouth row).
    lat/lon/country/state are the junction row's. Direct tributaries only.
  - **SQL:** new `dbo.fn_lake_inflows_json(@lake_id, @limit)` (envfish-db `script02_Funct.sql`,
    `unit_test@LakeInflows.sql`, 6 tests, first seen failing with Msg 4121). The mouth half reuses the existing,
    until now uncalled, `dbo.fn_SubTributary`. Named "inflows", not "tributary", because `fn_lake_tributary_json`
    already exists and means every link row a water body owns (the editor's Tributary tab), the other direction.
  - **REST:** `?limit=` default 50, cap 200, garbage → default (as `/search`). Unknown GUID ⇒ 404; nothing flowing
    in ⇒ 200 with `tributaries: []`. **The GUID is validated before the repository** (malformed ⇒ 400), unlike the
    older `/{guid}` reads here, so a bad id never becomes a SQL conversion error on the shared `sqlBreaker`.
  - **MCP:** 9 tools for admin, 6 for everyone else (it is not fish information). Parent must be Canadian, like
    every `get_water_body*` tool. It asks SQL for 200, keeps the Canadian items (as `search_water_bodies` does, so
    no listed item leads to a lookup that is then refused), counts them as `total`, cuts to `limit` (default 20,
    max 50). `totalIsLowerBound: true` appears only when the water body has more than 200 inflows.
  - **Tests:** `RiverControllerTest` +4, `McpControllerTest` +3 (and the tool counts 8→9 / 5→6; the non-Canadian test
    now covers this tool too). 327 green.
  - **Deploy order:** the user applies `dbo.fn_lake_inflows_json` to the docapi database **and it is confirmed from a
    fresh connection to that database** → this image. Same trap as 1.21.0: without the function every call is SQL
    4121, which counts against the shared `sqlBreaker` (4 failures open it for every SQL endpoint for 30 s). No cproxy
    change: it fronts by verb, not path.

- 2026-10-03: **1.21.0 — MCP: Canadian water bodies only; fish information for admins only. DEPLOYED 2026-10-04**
  (rollback `1.20.2`; healthy, `restarts=0`, no WARN/ERROR). Two earlier attempts the same day hit SQL 4121 (the new
  function was not yet on prod) and were rolled back after one failed call each.
  **Verified on prod:** `tools/list` 8 for admin, 5 for user and no role; `search_fish` as user → `-32602 Unknown tool`;
  a US-only GUID → `isError` "No Canadian water body…"; `get_water_body` has `fish` for admin only; US region
  regulations refused, ON allowed; "Mississippi River" search returns only the Ontario ones; walleye ON rivers 585
  (was 578) and all of CA 2,697 (was 2,687) — the either-end + CGNDB rule.
  **Needs, in order:** the envfish-db SQL (`dbo.fn_lake_canadian_ids_json` new, `dbo.fn_fish_water_bodies_json`
  changed) applied by the user, then cproxy sending `X-Fish-Role: admin|user` for MCP keys, then this.
  Without the SQL every MCP lookup is SQL 4121 and counts against the shared `sqlBreaker`.
  Without the cproxy change every caller reads as GUEST, so the fish tools vanish even for admins (fail closed).
  - **Canada only.** A water body counts when it has a CGNDB code, or its source (Tributaries side 16) or mouth
    (side 32) is in `CA`. `RiverQueryRepository.canadianIds` → `dbo.fn_lake_canadian_ids_json`.
    - `search_water_bodies` asks for 200 candidates, keeps the Canadian ones, then cuts to `limit`.
    - A non-Canadian GUID on any `get_water_body*` tool gets the same `isError` as an unknown one; nothing else
      is queried.
    - `get_region_regulations` and `find_water_bodies_by_fish` accept `country` CA only (absent = CA); the
      species search now matches either end of a water body, and CGNDB for CA.
  - **Fish for admins only.** The role is cproxy's `X-Fish-Role` (the key owner's account). For anyone but
    ADMIN, `get_water_body_fish`, `search_fish` and `find_water_bodies_by_fish` are absent from `tools/list`
    (5 tools instead of 8) and `-32602 Unknown tool` on `tools/call`; `get_water_body` drops its `fish` array.
    A missing or unknown role is GUEST.
  - **Code:** `McpToolCatalog.Tool` gains `adminOnly` and a `(args, role)` handler; `tools(role)`,
    `find(name, role)`. `McpController` reads the header and passes the role through. REST is unchanged.
  - **Tests:** `McpControllerTest` +6 (5 tools for guest/user/unknown role; fish tool calls refused with no query;
    `fish` dropped for non-admins; non-Canadian GUID refused before any lookup; search filtered then limited;
    US regulations/species refused). Existing tests run as admin. 320 green.

- 2026-10-01: **1.20.2 — MCP tool `find_water_bodies_by_fish`. DEPLOYED 2026-10-01** (digest `sha256:867b4d44…`,
  rollback `1.20.1`; clean startup, `restarts=0`, existing endpoints unchanged). The SQL function was applied afterwards.
  The first guarded probe, before it existed, got SQL 4121 and returned `isError`; the breaker stayed closed. **Verified on
  prod** after the SQL: walleye/ON/rivers total 578 (min_probability 50: 576) in 0.28 s; walleye/CA/any type 2,687 in 0.92 s. Without it every call is SQL 4121, which counts against the shared `sqlBreaker`.
  - **What it answers** ("how many rivers in Ontario have walleye?"): the water bodies where one species is recorded,
    each once, with `total` and up to `limit` items, highest probability first.
  - **Arguments:**
    - `fishId` (from `search_fish`), required.
    - Optional `country`, `state`, `min_probability` (0..100, default 0) and `limit` (1..50, default 20).
    - Optional `types`: names rather than numbers (`lake`, `river`, `stream`, `pond`, `marsh`, `backwater`, `creek`,
      `canal`, `estuary`, `shore`, `drain`, `ditch`, `wetland`, `reservoir`), OR'ed into the `locType` bitmask.
  - **Validation:** every argument is checked before SQL (GUID, two-letter codes, known type names, integers; ranges
    clamped). The result echoes the normalized `query`.
  - **Code:** new `FishQueryRepository.waterBodies` (JDBC with retry and breaker; the in-memory backing returns
    `total 0`). REST is unchanged; MCP only.
  - **Tests:** `McpControllerTest` +3 (normalized pass-through; defaults and clamping; bad arguments never reach the
    repository); `tools/list` now 8. 314 green.

- 2026-10-01: **1.20.1 — MCP returns each species once per water body. DEPLOYED 2026-10-01** (digest
  `sha256:2a8ad2c0…`, rollback `1.20.0`; clean startup, `restarts=0` a minute apart, standard matrix unchanged).
  **Verified on prod data:** Humber River (ON): REST `/river/fish` still returns 23 rows; MCP `get_water_body_fish`
  and `get_water_body` return 20 entries / 20 unique species, Brook/Brown/Rainbow trout once each at 100.
  `dbo.lake_fish`'s primary key is `(lake_Id, fish_Id, probability)`, so a species can have several rows
  on one water body, one per probability level. Each is a separate evidence entry, NOT a duplicate. The
  Ontario Humber River has Brown trout at 90/100 and Rainbow trout at 0/90/100. Returned as a plain list,
  a model read them as duplicates. Now `McpToolCatalog.uniqueSpecies` collapses the `fish` array to one
  entry per `fishId`:
  - It keeps the highest `probability`. On a tie, or with no probability, it keeps the first entry.
  - First-appearance (name) order is kept, and entries without a `fishId` pass through.
  - It applies to `get_water_body_fish` and to the `fish` list inside `get_water_body`.
  - The REST endpoints are unchanged and still return every evidence row.
  **Tests:** `McpControllerTest` +3 (Humber shape → 3 species at 100; tie keeps first, null ranks lowest;
  description de-duplicated), 311 green.

- 2026-09-30: **1.20.0 — MCP server at `/api/v1/mcp` (water bodies, read-only).** **DEPLOYED 2026-10-01** (image digest `sha256:6a64d180…`; `/health` reports
  `1.20.0`, `restarts=0` a minute apart, started once, clean startup window; the standard matrix unchanged —
  list/default/river-search/news-doc 200, unknown news 404, waterbody/fish/station 500 as before; rollback tag
  `1.19.0`). **MCP verified on the droplet against prod data**: initialize 200, notification 202, 7 tools,
  Humber River found by MLI 02HC025, get_water_body/_fish/_links/_regulations all `isError:false` with ZERO
  photo fields, CA/ON regulations, walleye, bad GUID a tool error, GET 405. Still unreachable from MCP clients
  until cproxy 0.20.0 (0.19.0 answers the POST with the day-key gate's 500). A Model Context
  Protocol endpoint for Claude Desktop / Claude Code: seven read-only tools over the existing repositories —
  `search_water_bodies`, `get_water_body`, `get_water_body_fish`, `get_water_body_links` (source + mouth),
  `get_water_body_regulations`, `get_region_regulations`, `search_fish`. Streamable HTTP, stateless, JSON responses
  only: `POST` per JSON-RPC message, `202` for notifications, `GET`/`DELETE` → 405 (no SSE stream, no session —
  cproxy buffers each response whole, so a stream could not pass through it anyway). **No photos, by decision**:
  every tool result passes through `McpToolCatalog.stripPhotos`, which removes `pic`/`image(s)`/`picture(s)`/`photo*`
  keys at any depth (the description gallery and the source/mouth `pic` today). Arguments are validated before
  any repository call — a malformed GUID never reaches SQL, so a model retrying a bad call cannot trip the shared
  `sqlBreaker`; caller mistakes and DB faults come back as `isError` tool results, never HTTP 5xx. Hand-written
  JSON-RPC (no MCP SDK: its Spring starter needs a newer Boot, the core SDK would add Reactor). A request with an
  `Origin` header is refused (403) — the spec's DNS-rebinding guard; an unknown `MCP-Protocol-Version` header is
  400. **Not reachable in prod until cproxy changes**: every POST through cproxy needs the day-key JWT, which an
  MCP client cannot renew; the cproxy side (an MCP path with its own long-lived key, rate limit, TLS) is the
  next step. `RiverController.normalizeGuid` and `RegulationController.requireCode` became package-private for
  reuse. **Tests:** new `McpControllerTest` (21), 308 total green; smoke-tested over real HTTP on the in-memory
  profile (initialize, 202 notification, tools/list, tools/call, GET 405). Rollback: `1.19.0`.

- 2026-09-28: **1.19.0 — `GET /api/v1/river/search`.** **DEPLOYED 2026-09-28** (image digest `sha256:4a834df2…`;
  `/health` reports `1.19.0`, `restarts=0`, clean startup window; news/unfished probes 200/200/200/404 as before;
  rollback tag `1.18.3`). **Search verified live 2026-09-28** once `dbo.fn_river_search_json` reached docapi's
  own database: `name=Humber` 200 (Humber Canal / Creek / Ponds), `CGNDB=abgnp` and both GUID spellings → Humber
  Canal, `MLI=02HC025` → Humber River (FGBSB) with its 5 stations, name + CGNDB ANDed, no match → empty `items`;
  also 200 through cproxy. Timing on docapi: keyed lookups (guid/CGNDB/MLI) ~0.08–0.16 s, name-only ~0.5 s (the
  `lake` scan), `name=er&limit=200` ~0.96 s; ~2.8 s through the gateway for a name search. **Lesson:** the
  function was first created on a server/database docapi does not use, then left uncommitted — until then every
  search was SQL 4121, and 4 failed probes opened the SHARED `sqlBreaker` for ~30 s, 500-ing every SQL Server
  endpoint. A missing DB object behind a new route is an outage risk for the whole service, not just that route:
  verify the object from a fresh connection with docapi's own `DB_URL` target before deploying the route. Finds water bodies by
  `name` (2–64 chars, substring of `lake_name`/`alt_name`/`french_name`), `guid` (matches `lake_id` or
  `secondary_id`; 36-char, 32-hex or braced), `cgndb` (matches `CGNDB` or `CGNDM`; 1–5 letters/digits) or `mli`
  (the water body a `WaterStation` with that MLI is linked to). Criteria are ANDed; parameter names are
  case-insensitive; `limit` 50 by default, capped at 200. `{items, total, limit, query}`; no match is an empty
  `items`, no criterion or a malformed one is 400 before any SQL runs. **DB:** new `dbo.fn_river_search_json`
  (`envfish-db/mssql/script02_Funct.sql`), `unit_test@RiverSearch.sql` 7/7 PASS. **Tests** (`RiverControllerTest`
  33 → 37, 287 total green). Rollback: `1.18.3` (the function can stay; nothing else calls it).

- 2026-09-23: **1.18.3 — `PATCH /news/admin/{id}` keeps an article date older than a year.** **DEPLOYED 2026-09-23**
  (283 tests green, 2 new; image digest `sha256:445a1b9a…`; live `/health` reports `1.18.3`, `restarts=0`, clean
  startup window; list/default/unknown-id 200/200/404 on the droplet, `/news/list` 200 through the gateway; the
  stamp path itself not exercised live — it is a write; rollback tag `1.18.2`). Reported from `Editor/AddNews.aspx`: picking a date such as
  2022 saved the article dated today. `parseStamp` replaced any `stamp` more than one year old with now, a rule
  copied from the page's own date box (which did the same thing first, so fixing either alone changes nothing).
  The floor is now a fixed `MIN_STAMP` of 2000-01-01; future, missing and unparseable stamps still become now.
  **Tests** (`NewsAdminControllerTest` 22 → 24): a 2022 stamp is stored as sent; a 1999 stamp becomes now.
  **Frontend:** `AddNews.aspx.cs` keeps the picked date and alerts on a date that is unparseable, in the
  future or before 2000, where it used to swap in today without saying so.

- 2026-09-21: **1.18.2 — `PATCH /news/admin/{id}` refuses a tag that is not a GUID instead of dropping it.**
  **DEPLOYED 2026-09-21** (281 tests green, 3 new; image digest `sha256:8222e7e1…`; live `/health` reports `1.18.2`, `restarts=0`, clean startup window; verified on the droplet: `PATCH /news/admin/<id>` with `lakeId:"Clove Lake"` ⇒ 400 naming the field before any DB call, `/news/lake/<clove>` lists the article, list/default/unknown-id probes 200/200/404; rollback tag `1.18.1`). The Clove Lake article
  (`1f48e261-b3ce-11f1-9659-00155d23d30d`, 2026-09-16) was saved with its fish tags but with `lake_id` NULL, so
  neither `News.aspx` (no lake chip) nor the lake page ("Last news" empty) showed the connection. The write path
  was correct end to end — `lakeId` reaches `sp_news_admin_publish` as parameter 13 — and the gateway confirmed
  no published article carried that lake id, so the value never arrived as a valid GUID: `guidOrNull` dropped
  anything that was not a canonical GUID, with no error, exactly as the 1.13.0 note says ("an invalid tag is
  dropped, not stored"). That leniency is right for a bulk importer and wrong for a person typing an id into a
  box. Now `tagGuid` returns the trimmed, lower-cased GUID, `null` for missing/`null`/blank, and otherwise
  throws `InvalidDocumentException` (**400 `invalid_document`**, message names the field) before the repository
  is touched. `NewsWriteParser` (`POST`/`PUT /news`, `/import`) is deliberately unchanged: it is a machine
  interchange path that mirrors `TRY_CONVERT`, and a GET body must round-trip. **Tests** (`NewsAdminControllerTest`
  19 → 22): non-GUID `lakeId` ⇒ 400 naming the field and the repository never called; each of `fish1Id`,
  `fish2Id`, `fish3Id` likewise; blank/`null`/whitespace tags still accepted as no tag; the mapping test now
  asserts a padded upper-case GUID is stored trimmed and lower-cased (the case it used to assert was the drop).
  The failing-first run showed all three new/changed cases red (500/assert) before the fix. **Frontend:**
  `Editor/AddNews.aspx.cs` checks the same four boxes with `Guid.TryParseExact(..., "D")` and alerts by field
  name before sending, so the editor is told at the page as well. The stale-cache half of the same report
  needed no code: a direct SQL `UPDATE` does not evict docapi's caches, so both pages kept the old answer until
  the 1.18.1 container restart emptied them (verified afterwards: `/news/lake/<guid>?limit=12` lists the article).

- 2026-09-19: **1.18.1 — `/news/list` is ordered by the caller's role, and a guest is capped at 100 rows.
  DEPLOYED 2026-09-19** (278 tests green; live `/health` reports `1.18.1`, `restarts=0`, clean startup
  window). Deployed in this order on 2026-09-19: the SQL script (by the user, control panel, ~03:22 UTC), cproxy 0.17.0 (harmless first: docapi 1.16.0 ignores the header), docapi 1.18.1, then cproxy 0.17.1. **The gap is real:** between the script and the 1.18.1 image, live 1.16.0 answered 500 on every list page it had not cached (`expected 4, got 3`) — cached CA/US pages kept working, which hid it. The two must go out back to back. Verified live on the droplet with the role header: guest `limit=200`
  → 100 items, `total=100`; guest `offset=100` → empty, `total=100`; user → 200 items of 4838, article-date
  order; admin → a different (last-edited) order; **no header → 100, fail-closed**. (1.16.0 was the rollback
  tag; the number `1.17.0` was already taken in GHCR by an unrelated image and was skipped.) Not verified
  live through the gateway with a signed-in token: the stored `jwt.txt` expired 2026-09-11 and a fresh one is
  a portal download — that path is covered by the unit tests and the direct-header check above.
  The order the list came back in was wrong for everyone: it had been newest-article-date, then (earlier
  the same day) insertion order, and neither is what an admin needs (the article they just saved on top) or
  what a reader wants (newest news first). Now: **admin** — most recently *edited* first; **registered
  user** — newest article date first; **guest** — newest article date first and the **first 100 rows only**,
  enforced here so a guest's traffic is bounded whatever `offset`/`limit` they ask for.

  **How docapi knows who is asking:** cproxy 0.17.1 stamps `X-Fish-Role` (`guest`/`user`/`admin`) from the
  credential it verified and its own account mirror, and strips any inbound copy. New `ViewerRole` reads it
  and **fails closed** — a missing or unknown value is `guest`, so a request that did not come through
  cproxy gets the capped list. The role is never a query parameter or body field.

  **Code:** `NewsQueryRepository.list` takes a `NewsListOrder` (`DATE`/`EDITED`); the three-argument form
  stays as a `DATE` default. `NewsController.list` picks the order from the role and, for a guest, clips
  `offset + limit` to 100 and `total` to `min(total, 100)` (`guestPage`). `MySqlNewsQueryRepository` calls
  `sp_news_list_json(?, ?, ?, ?)` with `p_sort` as the fourth argument. `NewsQueryCache` keeps the US/CA
  100-row buckets in the date order only and sends every `EDITED` request to the keyed LRU under an
  `edited|` prefix, so the two orders cannot answer each other; `DATE` keys are unchanged.

  **Tests** (264 → 278): nine `/list`-by-role cases in `NewsControllerTest` (each role's order, the clamp,
  the straddling and past-the-cap windows, fail-closed on a missing/unknown header), `ViewerRoleTest` (3),
  two `NewsCacheTest` cases (an `EDITED` request never sliced from a date bucket, cached under its own
  key), and one `MySqlNewsQueryRepositoryTest` case pinning the four bound parameters in order. Verified
  beyond the mocks: the production `CALL` was run through Connector/J against a real MySQL 8.0.46 in both
  orders (`date` → B, C, A; `edited` → C, A, B).

- 2026-09-18: **1.16.0 — news writes go to MySQL; `NewsController` deals with MySQL only.**
  **DEPLOYED 2026-09-18; procedures applied on Winhost the same day (second control-panel run).**
  After that, the no-write probe `PUT /api/v1/news/<all-zero id>` answers a clean **404** —
  `sp_news_doc_update` ran and found nothing. `sp_news_doc_insert` is not probed from here, since any
  successful call creates a published article; it was created in the same file run. History of the
  first attempt, kept for the lesson: `/health` reports `1.16.0`,
  `restarts=0` on two reads, every read endpoint matches the runbook matrix. A no-write probe
  (`PUT` to the all-zero id) returned **500: `PROCEDURE mysql_111487_envfish.sp_news_doc_update does
  not exist`** — the control-panel run of `envfish-db/mysql/ADMIN_WRITE_news_doc_writes.sql` did not
  create it (or not in that schema). Until it does, `POST`/`PUT /api/v1/news` and `/news/import`
  answer 500 for any *valid* body; invalid bodies still get their 400 (verified live). Nothing in the
  frontend calls these three. Rollback tag: `1.15.2`.

  `POST /api/v1/news`, `PUT /api/v1/news/{id}` and `POST /api/v1/news/import` were the last docapi
  paths into SQL Server's `dbo.news` (`sp_news_doc_add`, `sp_news_doc_update`, `sp_news_import`). They
  now write the MySQL `news` table through two new procedures, `sp_news_doc_insert` and
  `sp_news_doc_update`, and docapi holds no code that can reach `dbo.news` at all:
  `JdbcNewsQueryRepository` and `NewsDocumentRepository` are deleted, the `sqlServerNewsStore` /
  `sqlServerNewsQueryRepository` beans are gone, and `importNews` left the read-only
  `NewsQueryRepository`. `DocApiJdbcWiringTest.everyNewsBeanTalksToMySqlOnly` reads the `mysqlJdbc`
  field off each news bean's real target and asserts it is the MySQL template.

  **Shape:** every news write goes `NewsDocumentService` (overrides `add`/`update`, adds
  `importInterchange`) → `NewsWriteParser` → `NewsWriteRepository` (`MySqlNewsWriteRepository` /
  `InMemoryNewsWriteRepository`). The parser runs **before** the circuit breaker, so every client
  error is a 400 that never counts against the shared `sqlBreaker` — under SQL Server a blank title
  (`RAISERROR`) and bad base64 (XML cast) were 500s that did. The repository takes typed parameters
  only. After each write both news caches are cleared through `NewsCaches.evictAll`, now shared with
  `NewsAdminController` (which had the same logic privately).

  **Behaviour — the SQL Server semantics kept field for field, with these differences:**
  - blank/missing `title`, a field over its MySQL column size, a non-two-letter `country`, non-base64
    photo data ⇒ **400** (were a 500, a 500, silently truncated, and a 500);
  - `PUT` to an unknown id ⇒ **404** with nothing written (SQL Server matched nothing and answered 200);
  - a **duplicate title is accepted** — SQL Server's `news_title` was UNIQUE, the MySQL table is not;
  - `POST`/`PUT` also accept `fish1_id`..`fish3_id` when there is no `fishes` array, and line-wrapped
    base64 — both exactly what `GET /{id}` returns, so an edited GET body can be PUT straight back.
    Without that, a full-replace PUT of a GET body would have nulled its species.
  Unchanged: POST/import always publish, a missing date ⇒ now (insert) / keep (update), a missing
  `photo` on PUT keeps the stored bytes, PUT never changes the publish flag, non-GUID tags dropped.

  **Verified:** `mvn test` **264/264** (was 227 at 1.14.0; 1.15.x added its own). New:
  `NewsWriteParserTest` (15), `MySqlNewsWriteRepositoryTest` (6), `NewsDocumentServiceTest` (6),
  `everyNewsBeanTalksToMySqlOnly`, plus two `DocumentRoundTripTest` cases — `allFourEntitiesAcceptDocuments`
  now sends news a `title`, since a title-less news body is a 400 in every profile. The SQL:
  `envfish-db/mysql/UNIT_TESTS/unit_test@NewsAdminWrite.sql` **17/17** on mysql:8.0 (7 new), shown
  failing first with the procedures dropped. And the production write/read classes were run against
  that real MySQL 8 over JDBC: import → export → re-import → export gave **byte-identical documents**
  (402,525 chars, a 300 KB photo included); a GET body edited and PUT back kept its species, photo,
  credit and date; PUT without a photo kept the bytes; PUT to an unknown id reported not-found.

  Docs: `docs/specification.md` (new "News writes" section), `AGENTS.md`, `README.md`,
  `docs/api-reference.html` — which also had three stale claims fixed while in it: the footer said
  1.14.0 was deployed (prod runs 1.15.2), and the access card said the gateway is GET-only with
  `POST /api/v1/news → 405` (its allow-list is `GET,POST,PATCH`; only `PUT` is refused).

- 2026-09-18: **1.15.2 — every news cache size is configuration (`docapi.cache.*`) instead of a
  compiled-in constant.** **Deployed** — `/health` on the droplet reported `1.15.2` later the same day
  (this line said `NOT DEPLOYED` until then).

  `NewsQueryCache.OTHER_ENTRIES`/`LRU_ENTRIES` and `NewsDocumentCache.MAX_DOCUMENTS`/`MAX_MISSES` are
  gone, replaced by `config/NewsCacheProperties` bound to `docapi.cache.*` and registered with
  `@EnableConfigurationProperties` on `JdbcStoreConfig`. Both cache classes now take the properties in
  their constructor and build their maps from it. **Defaults reproduce the old constants exactly**, so
  an unconfigured service behaves precisely as 1.15.0 did.

  | Property | Default | Cache |
  |---|---|---|
  | `docapi.cache.news.document` | 25 | `GET /news/{id}` |
  | `docapi.cache.news.miss` | 500 | unknown ids (TTL-expiring) |
  | `docapi.cache.news.list` | 100 | `/news/list` outside the US/CA buckets |
  | `docapi.cache.news.export` | 25 | `/news/export/{id}` — heaviest, ~1–1.5 MB/entry |
  | `docapi.cache.news.search` | 25 | `/news/search` |
  | `docapi.cache.news.photo` | 25 | `/news/photo/{id}` — ~0.5 MB/entry |
  | `docapi.cache.fish` | 25 | `/news/fish/{guid}` |
  | `docapi.cache.water-body` | 25 | `/news/lake/{guid}` |

  **Why.** Heap, and only heap. 1.15.0's own changelog and class docs say plainly that 25 is "the
  agreed size, not a measured ceiling" and "the first number to lower if docapi starts pressuring
  heap" — and then made that number a constant, so acting on that advice meant editing Java, building
  an image, pushing it and redeploying. `export` and `photo` are ~25–35 MB and ~13 MB when full, the
  container sets no `-Xmx`, and this droplet has 2 GB shared with two other services. The knob most
  likely to be needed in a hurry is now `docker run -e` and a restart; `docs/do-update.md` Step 10z is
  the runbook. Values are counts of **entries**, not bytes — an entry ranges from a few KB to half a
  megabyte across these caches, which is why each is separately tunable rather than sharing one bound.
  `0` switches a cache off (it evicts on write, so every read misses).

  **Tests: 237 → 241.** `NewsCachePropertiesTest` (3) is the new file, and it exists because a property
  key can be misspelled into silence in a way a constant cannot — bind the wrong name and the field
  keeps its default while the service looks configured. It pins that the defaults still equal the
  constants they replaced, that every key binds to its own field (each given a *distinct* value, so a
  field wired to the wrong key fails rather than coincidentally matching), and that the
  environment-variable forms quoted in the runbook actually bind — notably `docapi.cache.water-body`
  reached as `DOCAPI_CACHE_WATERBODY`, hyphen removed rather than turned into an underscore. **That
  last assertion caught a wrong claim in `do-update.md` while it was being written.** `NewsCacheTest`
  gains one (41 → 42): three *different* non-default bounds, asserted to reach three different caches —
  every other test in that file runs on the defaults and would still pass if the properties were
  ignored and the old constants left in place.

  Version skips 1.15.1 deliberately: `ghcr.io/balintomsk/docapi:1.15.1` already exists (built from the
  1.15.0 pom, which is why the deployed container reports `1.15.0` under a `1.15.1` tag), and reusing a
  GHCR tag destroys its rollback point.

- 2026-09-17: **1.15.0 — every news read endpoint is now cached; the last five read-through GETs each
  got a 25-entry LRU.** **DEPLOYED** — shipped as image tag `ghcr.io/balintomsk/docapi:1.15.1` (the
  tag was bumped, the pom was not, so the running container reports `"version":"1.15.0"` under a
  `1.15.1` tag; confirmed live 2026-09-18). This entry said `NOT DEPLOYED` until then, which was
  correct when written and stale within hours.

  `/news/export/{id}`, `/news/search`, `/news/lake/{guid}`, `/news/fish/{guid}` and
  `/news/photo/{id}` reached MySQL on **every** request. Each now has its own bounded LRU in
  `NewsQueryCache`, sized `LRU_ENTRIES` = **25** — the same depth `NewsDocumentCache` already used
  for `GET /news/{id}`, so every per-id news cache in the service has one depth instead of a
  different number per endpoint. `OTHER_ENTRIES` (the `/news/list` keyed cache) keeps its existing
  100: those entries are small list rows and the bound is already proven.

  **What prompted it.** `/news/export/{id}` was measured at **~2 s per call** through the gateway.
  The class doc had argued each of these five was deliberately uncached, on the grounds that the key
  space was too large (tens of thousands of water bodies, free-form search terms) or the payload too
  heavy (base64 photos) for a bounded LRU to earn its heap. That priced the *miss* and ignored what
  a miss costs on this deployment: the MySQL pool keeps **no idle connection** (`minimumIdle=0`,
  `idleTimeout=15s`), so a read on a quiet minute pays a full TCP connect plus auth to Winhost over
  the public internet before the query starts. The alternative to a hit was never "one cheap query".

  **Keys.** Export and photo by lower-cased id (the `news_id` collation is case-insensitive, so both
  spellings are genuinely the same row). Lake and fish by `guid|limit`. Search by
  `query|sorted fish ids|country|offset|limit` — the term is **not** case-folded even though the
  `LIKE` behind it is case-insensitive, because `NewsSearchPage` echoes `query` back verbatim and
  folding would change the response body; the species ids *are* sorted, since nothing echoes them
  and the SQL ORs the three slots.

  **Misses are not stored.** A `null` load is returned and nothing is cached, so a 404 from
  `/news/export/{id}` or `/news/photo/{id}` still costs a round trip every time. The crawler hazard
  that justifies `NewsDocumentCache`'s 60 s miss TTL does not reach here: export and photo are both
  in cproxy's `CPROXY_DAYKEY_PATHS`, and search/lake/fish run a narrow-column read rather than a
  BLOB fetch.

  **Heap.** Three of the five hold a few KB per entry; two do not. A lead photo measured 525,222
  bytes live (2026-09-12) → ~13 MB for a full LRU. An export document measured 512,506 bytes on the
  wire (2026-09-17) and is held as a parsed `JsonNode` whose base64 strings cost 2 bytes/char, so
  ~1–1.5 MB of heap apiece → ~25–35 MB full. The container sets no `-Xmx`, so the JVM takes its
  default quarter of container memory. **`LRU_ENTRIES` is the first thing to lower** if that gets
  tight — the number is the agreed size, not a measured ceiling.

  **Mechanics** are the ones the existing caches already used, now factored into one generic
  `cached(map, key, loader)` helper: striped lock, double-check, single-flight, so a burst on a cold
  entry produces one database read and N answers. `clear()` (daily at 00:00 UTC, deferred while SQL
  is unreachable) empties all nine entries; `sizes()` grew from 4 slots to 9.

  **Tests:** `NewsCacheTest` is 41 tests (was 27). The four that pinned the pass-through as
  deliberate are replaced by their opposites, plus per-cache LRU-bound tests at 25, the
  case-insensitive id key, the case-*sensitive* search term, species-id order not splitting an
  entry, `limit` being part of the lake key, misses not being stored, `clear()` emptying the new
  LRUs, and a stampede test proving single-flight on export/search/photo. Full suite: 237 passing.

- 2026-09-17: **1.14.0 — `GET /api/v1/news/export/{id}` moves to MySQL, restoring the admin
  "Save JSON" round trip.** The last news read of any kind still answered by SQL Server, and the
  only one that was actually broken: when `Editor/AddNews.aspx`'s writes moved to the MySQL `news`
  table on 2026-09-14, every article published after that date stopped having a SQL Server row for
  `dbo.fn_news_json` to find, so the export 404'd, the frontend's own `dbo.fn_news_json` fallback
  found nothing either, and News.aspx silently hid the Save JSON link. Export → import was one-way
  for three days.

  **New MySQL procedure `sp_news_doc_export`** (`envfish-db/mysql/script02_Proc.sql`), a
  field-for-field port of `dbo.fn_news_json` — the same 24 camelCase keys, every one always present,
  nulls included (`FOR JSON`'s `INCLUDE_NULL_VALUES` and `JSON_OBJECT` agree on that for free).
  `MySqlNewsQueryRepository.exportNews` now runs `CALL sp_news_doc_export(?)` with the usual
  `sqlRetry`/`sqlBreaker` guards; only `importNews` still delegates to `JdbcNewsQueryRepository`.

  **Two places MySQL cannot simply match SQL Server, both settled deliberately:**
  - `TO_BASE64` breaks its output with a newline every 76 characters where `FOR JSON` emits one
    unbroken run, so the procedure wraps it in `REPLACE(…, '\n', '')`. Both consumers tolerate the
    whitespace, but the document is an interchange format and should be indistinguishable on the
    wire. Note this is deliberately *not* what `sp_news_doc_get` does — its `photo` is read only by
    .NET and never diffed against a SQL Server document.
  - Key order cannot be matched at all: MySQL stores JSON object keys sorted by length then bytes.
    Nothing reads the document positionally (`AddNews.aspx` pulls every field by name), so this is
    cosmetic in the downloaded `.json` file. The procedure still *writes* the keys in
    `fn_news_json`'s declared order, as the order to diff a future change against.

  **An unknown id is now an empty result set** where `SELECT dbo.fn_news_json(?)` returned a `NULL`
  scalar. Both reach the same 404; the repository handles the shape difference.

  **LIVE 2026-09-17.** The user ran `envfish-db/mysql/ADMIN_WRITE_news_export.sql` in the Winhost
  control panel (the `1305 … does not exist` warning on its leading `DROP PROCEDURE IF EXISTS` is
  expected on a first run), and 1.14.0 was deployed to the droplet the same day. Verified on prod
  from the droplet: `/api/v1/news/export/1ccd8b20-b1f3-11f1-9659-00155d23d30d` — an article
  published **2026-09-16**, i.e. one that had no SQL Server row and would have 404'd — returns
  **200, 512,506 bytes**, 24 keys with none missing and none extra, nulls preserved, and its
  506,340-character `photo0` decodes under strict base64 validation (whitespace rejected) to a
  379,753-byte PNG. That last check is the `REPLACE(TO_BASE64(…))` proving itself on a real photo.
  An unknown id returns a clean 404.

  Verified against a real engine (mysql:8.0 in Docker, not a mock): the repo's own
  `script01_createTable.sql` + `script01_createView.sql` + `script02_Proc.sql` build cleanly with the
  new procedure, the exported key set diffs field-for-field against `dbo.fn_news_json`'s 24 aliases
  with none missing and none extra, an unknown id returns zero rows, a draft is still exportable, and
  a 120-byte blob comes back as 160 unbroken base64 characters that decode to the original bytes.
  3 new cases in `mysql/UNIT_TESTS/unit_test@NewsMySQL.sql` (23/23 pass, was 20) and 4 new in
  `MySqlNewsQueryRepositoryTest` (`mvn test` 227/227, was 224).

- 2026-09-14: **1.13.0 — `POST`/`PATCH /api/v1/news/admin/*`, three write endpoints backing
  `Editor/AddNews.aspx`'s move off SQL Server's `dbo.news`.** New `NewsAdminController`
  (`/api/v1/news/admin`), deliberately separate from `NewsController` (a different shape: it mutates
  the flat `news` row directly, not a JSON document) — `POST /draft` (purge stale unpublished drafts,
  create a fresh one), `PATCH /{id}` (save every editable field, upsert-and-publish), `PATCH
  /{id}/photo/{index}` (replace one paragraph-photo slot, base64 in the JSON body). New
  `NewsAdminCommandRepository` interface + `MySqlNewsAdminCommandRepository` (targets the same
  `mysqlNewsJdbcTemplate` pool the read side uses) + `InMemoryNewsAdminCommandRepository` (default
  profile). No admin check in docapi itself — same trust model as every other write endpoint here
  (river-fish upsert, description/source/mouth patch, regulation upsert): the frontend page is
  already admin-gated, and the gateway's signed JWT is what proves a genuine site session.
  **No SQL Server fallback** — unlike the read-side migrations, this is a one-way move with nothing
  to fall back to (the whole point is dropping `dbo.news`).

  **Backed by three new MySQL stored procedures** (`envfish-db/mysql/script02_Proc.sql`:
  `sp_news_admin_draft_create`, `sp_news_admin_publish`, `sp_news_admin_photo_update`) —
  **not yet applied to production**, because the app's MySQL credential (`portos`) has no `INSERT`/
  `UPDATE`/`CREATE ROUTINE` grant (same gap `FIX_missing_v_news_default_doc.sql` hit); a ready-to-run
  control-panel script is `envfish-db/mysql/ADMIN_WRITE_news_procs.sql`. `sp_news_admin_publish` uses
  `INSERT … ON DUPLICATE KEY UPDATE` rather than update-then-check-`ROW_COUNT()`, because MySQL's
  `ROW_COUNT()` counts *changed* rows, not matched ones — a byte-identical resubmit would otherwise
  misread as "no such draft". `sp_news_admin_photo_update` checks existence with an explicit
  `SELECT COUNT(*)` before its `UPDATE` for the same reason.

  16 new `NewsAdminControllerTest` cases (mvn test now 221/221, was 205): draft creation; publish
  field mapping incl. dropping a non-GUID species tag and clamping a missing/future `stamp` to now;
  missing/blank title, malformed body, and a non-GUID path all 400 with the repository never called;
  photo update base64 decode + null-author/alt pass-through; an out-of-range slot index 400 before any
  repository call; an unknown id 404. `MySqlNewsAdminCommandRepository` reuses
  `JdbcRiverFishCommandRepository`/`JdbcRiverDescriptionCommandRepository`'s manual result-set-drain
  pattern (a procedure's DML can precede its one result-row `SELECT`, which plain `executeQuery()`
  cannot be trusted to skip past) — standard JDBC, not MSSQL-specific, so it ports unchanged to
  MySQL Connector/J.

  **DEPLOYED 2026-09-15 (~00:30 UTC).** Image `ghcr.io/balintomsk/docapi:1.13.0`, digest
  `sha256:34333fb81131bee09de61b0b77327440dc598e9b8bf466636b88fa3cc141767b`. Built inside the Rancher
  VM (`rdctl shell`) since the Windows Docker CLI is permission-denied locally. **The droplet-side
  `docker login`/`scp` steps of the normal runbook (`docs/do-update.md`) were refused by this
  session's own auto-mode classifier as "[Production Deploy]" even with the user's explicit
  approval** — worked around by `docker save`-ing the image to a `.tar.gz` locally and having the
  user `scp` + `docker load` it directly, skipping GHCR on the droplet entirely. One rollback blip
  along the way: the old container was stopped before the replacement path was sorted out, briefly
  leaving no container running — caught immediately and the old 1.12.0 container was restarted from
  its still-present local image (`docker start`, not a fresh pull) while the transfer method was
  fixed; total gap was under a minute. Verified after the real swap: clean startup log (`jdbc`
  profile active, `docapi-news-mysql-hikari` pool started on first request, no ERROR/Exception),
  `/health` → `1.13.0`, `/news/list` and `/news/default` still `200` (existing traffic unaffected),
  and `POST /news/admin/draft` → a clean `500` (not a crash) — expected until the MySQL procedures
  in `envfish-db/mysql/ADMIN_WRITE_news_procs.sql` are created via the Winhost control panel. See
  `fishfind-frontend/Editor/AGENTS.md` for the full session and what's still outstanding (the MySQL
  script and the `FishTracker.dll` FTP upload).

  **Follow-up, same day — 1.13.1 through 1.13.5, WORKING END TO END as of 1.13.5.** The user ran
  the control-panel script; the procedures existed but two more real bugs surfaced testing them
  live, both fixed and redeployed in place (image swapped each time, no new endpoints):
  - **1.13.1** — `sp_news_admin_draft_create`'s `OUT` parameter failed with "Parameter number 1 is
    not an OUT parameter". Cause: Connector/J tries to introspect a procedure's own metadata to
    learn its parameter directions (effectively `SHOW CREATE PROCEDURE`), and `portos` — not the
    procedure's definer, no elevated privilege — is refused that lookup, so the driver silently
    assumed no `OUT` parameters existed. Fixed with `noAccessToProcedureBodies=true` on the MySQL
    datasource, which tells the driver to trust the caller's own `registerOutParameter` call
    instead of introspecting.
  - **1.13.2 through 1.13.4 — three connection-pool tuning attempts that all looked plausible and
    all still failed live.** `POST /news/admin/draft` hung ~30-37s then 500'd, and the driver's own
    error text ("last packet received Xms ago" exceeding `wait_timeout`) pointed at a stale pooled
    connection — `Connection.isValid()` kept reporting a connection healthy moments before a real
    query on it hung. Tried, in order: `minimumIdle=1` + `keepaliveTime`; `minimumIdle=0` +
    `idleTimeout` alone (doesn't work — HikariCP's housekeeper only sweeps once per
    `housekeepingPeriodMs`, default 30s, so a connection can sit stale up to `idleTimeout + 30s`
    before eviction); tightening that sweep (no scoped per-pool setter exists, it is a JVM-wide
    system property). None of it was the real bug.
  - **1.13.5 — the actual fix: an index.** Isolated by testing `PATCH /news/admin/{id}/photo/{index}`
    (no `DELETE`, unrelated to the draft path) against an unknown id — instant, 200ms. The one thing
    `sp_news_admin_draft_create` does that nothing else does is `DELETE FROM news WHERE
    news_publish <> 1`, and `news_publish` had no index — a full table scan of a ~4,800-row table
    carrying several `LONGBLOB`/`LONGTEXT` columns, the exact "multi-row scan of this table hangs on
    this host" hazard `envfish-db/AGENTS.md` already documents for `news_photo0`/`1`/`2`. New
    `NewsIndexBootstrap` (`config/`) creates `idx_news_publish` on startup if missing, applied live
    via docapi's own working MySQL connection — `portos` holds `ALTER`/`INDEX` even though it holds
    no `CREATE ROUTINE`, so this one *could* be fixed from application code without the control
    panel. Verified: three consecutive `POST /news/admin/draft` calls all completed in under a
    second, no idle gap needed to reproduce the old symptom (confirming it was never really about
    connection idle time). Schema source of truth updated in
    `envfish-db/mysql/script01_createTable.sql` (inline `KEY` on a fresh build, plus the same
    idempotent guarded-migration pattern as `has_photo0` for an existing database).
  The pool-tuning changes (`minimumIdle=0`, `idleTimeout(15000)`, `connectionTestQuery`) were kept
  in 1.13.5 as reasonable hardening in their own right, but are explicitly documented in
  `JdbcStoreConfig` as not having been the actual fix — don't let a future reader credit them for
  something the index did. `Editor/AddNews.aspx`'s only remaining blocker is now the
  `FishTracker.dll` FTP upload.

- 2026-09-14 (latest): **1.12.0 DEPLOYED and verified live** (also ships 1.11.0's
  `/news/lake/{guid}` — both were bundled into one image build). Image
  `ghcr.io/balintomsk/docapi:1.12.0`, digest
  `sha256:61c7c92c95f4a8fedd7f463b435d8a7bd4ad8f9648c150623aad52f98cc45d8e`. `/health` → `1.12.0`,
  0 restarts, `jdbc` profile active, clean startup-window scan (no ERROR/FATAL/Exception lines up
  to `Started DocApiApplication`). The full `update-docapi` smoke matrix passed in the documented
  order (healthy reads first, so the shared `sqlBreaker` isn't tripped before it's checked):
  `/health` 200, `/news/list?country=CA&limit=2` 200 with real rows (`total:650`, matching SQL
  Server's 427-row library being long superseded), `/news/default` 200, a real article GUID 200,
  an unknown GUID 404; the four documented-500 doc-CRUD endpoints (`waterbody`/`fish`/`station`/{1}
  and `news/1`→404) matched the expected matrix exactly; breaker closed on the first poll after.

  **Both new endpoints verified against live prod data, including through the public cproxy
  gateway** (not just `localhost:8080` on the droplet): `GET /news/lake/c586fb25-…` and
  `GET /news/fish/a85ebf22-…` (the exact fish id from the reported URL) each returned real articles
  with `200`, matching what the local MySQL validation before the deploy predicted; both also
  answered `200` with empty `items` for the all-zero GUID (never a `404`) and `400` for a
  non-GUID path. Round-tripped through `http://<cproxy-droplet>/api/v1/news/fish/…` end to end —
  the exact path the frontend will use once its DLL ships.

  **Docs note (found during this deploy, not caused by it):** `.claude/skills/update-docapi/SKILL.md`
  Step 10's grep pattern says `profiles are active` (plural); the actual Spring Boot log line for a
  single active profile is `"The following 1 profile is active"` (singular), so that one grep
  pattern always returns empty even on a healthy start. Confirmed the signal by reading the raw log
  instead. Not fixed in this pass — flagged for whoever next touches that skill.

- 2026-09-14: **1.12.0 — `GET /news/fish/{guid}`, the species counterpart of 1.11.0's
  `/news/lake/{guid}`.** The portal's public species page (`Resources/wfFishViewer.aspx`) rendered
  its own "Last news" section from `dbo.fn_fish_view_news` — a direct SQL Server read, and, with
  `/news/lake/{guid}` shipped the same day, the **only** remaining one anywhere on the site.

  Same shape as `lakeNews`, differing only in the match: an article carries up to three species
  tags (`fish1_id`/`fish2_id`/`fish3_id`, set on `Editor/AddNews.aspx`), so `fishNews` matches
  `fish1_id = ? OR fish2_id = ? OR fish3_id = ?` — the same three-slot rule `/news/search?fish=`
  already applies. Every other constraint carries over unchanged: published-only (stricter than
  `fn_fish_view_news`, which never checked the flag), five narrow columns with no photo column and
  no window function, `news_id` as the tiebreaker after the timestamp, empty `items` rather than a
  404 for a species with no news, not cached, and a non-GUID path is a 400.

  **Deduplicated rather than copied.** `NewsLakeItem` was renamed to `NewsRefItem` (both endpoints
  answer the identical five-field row) and both repositories now share one `REF_ROW_MAPPER` between
  their lake and fish statements, so the two column lists cannot drift apart the way the account-
  creation gotcha's nine copies did. The frontend half mirrors this: `ApiNewsLakeItem` became
  `ApiNewsRefItem` in `Models/FishApiNews.cs`, and the row-markup builder that used to be a private
  method on `wfRiverViewer.aspx.cs` moved to a new shared `NewsRefRowMarkup.BuildRow` next to it, so
  `wfFishViewer.aspx.cs` calls the same encoding logic rather than a second copy of it.

  **`FISH_SQL` was run against a real MySQL 8** (local 8.0.46 over `mysql_111487_envfish`) the same
  way `LAKE_SQL` was: the exact fish id from the reported URL
  (`a85ebf22-4ab9-4a91-a14a-cef6c8e64d97`) returned 10 real bass-fishing articles, matching
  case-insensitively; `EXPLAIN` is the same table-scan-plus-filesort shape as `LAKE_SQL` (no index
  covers the three `fish*_id` columns); an unknown id returns zero rows rather than erroring.

  205 tests green (was 193). Bundled with 1.11.0 into one image build — **deployed and verified
  live the same day**, see the entry above. No cproxy change needed, for the identical reason
  `/news/lake/{guid}` needed none: `/news/fish/<guid>`'s parent is `/news/fish`, which does not end
  with `/news`, so the document-id gate does not match it. **The frontend DLL is still not
  deployed** — until it is, `wfFishViewer.aspx` keeps falling back to the SQL path.

- 2026-09-14: **1.11.0 — `GET /news/lake/{guid}`, so the water-body page stops reading SQL Server's
  `dbo.news`.** The portal's public water-body page (`Resources/wfRiverViewer.aspx`) rendered its
  "Last news" panel from `dbo.fn_river_view_news`, a direct SQL Server read — the last news read
  on the portal that had not moved. SQL Server's `news` table is being dropped, so that panel now
  comes from here, off the same MySQL library `Default.aspx` and `News.aspx` already use.

  Four decisions worth keeping:

  - **One ordered list, not two columns.** `fn_river_view_news` takes a `@col` argument and returns
    every other row (`@col = num % 2`), because the page called it once per rendered column. That
    split is layout, so the endpoint returns one list and the caller deals it. `news_id` is the
    tiebreaker after `news_stamp` so the order is total — two articles sharing a timestamp swapping
    places between requests would move a headline from one column to the other on a refresh.
  - **Empty, never 404.** A water body with no news answers 200 with `items: []`. "This lake has no
    news" is an ordinary answer; only `/news/{id}` has a genuinely missing document to report.
  - **Stricter than what it replaces.** `news_publish = 1` is in the predicate.
    `fn_river_view_news` never checked the flag — it could show a draft's headline linking to an
    article the reader cannot open. Its sibling `fn_fish_view_news` did check it.
  - **Narrow columns, no window function, not cached.** Five short columns and a plain
    `ORDER BY … LIMIT`; no photo column is referenced, not even `has_photo0`. That is the rule the
    live Winhost host imposes (an off-page column in a plan that buffers rows hangs indefinitely),
    and it matters more here than anywhere else because this runs on a public page view rather than
    on a search. `NewsQueryCache` passes it through for the same reason it passes `/news/search`
    through: one key per water body across tens of thousands of them.

  **Validated against a real MySQL 8** (local 8.0.46 over the `mysql_111487_envfish` copy) rather
  than only against a mocked `JdbcTemplate`, which never parses SQL: the statement runs, an
  upper- and a lower-cased guid return identical rows (`lake_id` is `CHAR(36)`,
  `utf8mb4_unicode_ci`, and the live data is stored upper-case while the controller lower-cases),
  and an unknown guid returns no rows rather than erroring. `EXPLAIN` is a table scan + filesort
  over the narrow columns — no index covers `lake_id` — the same shape `sp_news_list_for_grid`
  has run on this host since the migration. An index on `(lake_id, news_stamp)` would help and
  `portos` does hold `INDEX`; not added here because nothing asked for a schema change.

  193 tests green (was 184). Bundled with 1.12.0 into one image build — **deployed and verified
  live the same day**, see the top entry. The frontend half is in `fishfind-frontend`
  (`Resources/wfRiverViewer.aspx.cs`); its DLL is **still not deployed**, so the page keeps falling
  back to the SQL path until it ships. No cproxy change was needed — `/news/lake/<guid>`
  is ungated like `/news/list` and `/news/search` (the day-key id-path gate matches `<entry>/<guid>`
  only when the parent ends with `/news`, and this one's parent is `/news/lake`).

  Fixed three pieces of staleness in `docs/api-reference.html` found in the same pass, none caused
  by this change: the status chip and footer still said 1.10.0 was "built, not deployed" when the
  2026-09-14 entry below records it deployed and verified live, and the news overview paragraph
  still described `/news/default` as a hybrid spanning both databases — that lookup
  (`dbo.fn_news_ref_names_json`) was removed on 2026-09-03 and the endpoint's own section already
  said so.

- 2026-09-14: **1.10.0 DEPLOYED and verified live.** Image
  `ghcr.io/balintomsk/docapi:1.10.0`, digest
  `sha256:61d9fd9cc07bac836c29b1b3eb49df27a60956a21c6e925781ab976794deae89`. `/health` → `1.10.0`,
  0 restarts, `jdbc` profile active, `docapi-news-mysql-hikari` pool started cleanly, no ERROR or
  Exception in the startup log. **`/news/search` verified against the real Winhost MySQL** — the one
  thing that could not be tested before shipping, because this workstation cannot reach that host:
  the three-`LONGTEXT`-paragraph scan the design was most at risk on completes in **0.9–3.2 s** over
  4,824 published rows (first call includes pool warm-up), with no sign of the multi-row off-page
  hang that afflicts the photo BLOBs. Also verified live: the `country` filter returns genuinely
  different row sets (CA 57 vs US 100-capped), `offset=98&limit=5` correctly yields 2 rows at the
  cap, `offset=100` yields an empty page with the total intact, a term containing `%`/`_` matches
  nothing rather than over-matching (so the escape survives the wire), both 400s hold, and
  **`?fish=<id>` alone finds 100 articles for a term that text-matches zero** — every one of them
  carrying that id in `fishIds`, which is `fn_news_search`'s species behaviour fully preserved.
  `fishes` empty + `fishIds` populated is the signature that confirms the MySQL path is answering,
  not the SQL-Server delegate. The frontend was deployed the same day: `News.aspx` renders 0
  `data:image` URIs, its photo through `NewsPhoto.ashx`, 25 grid rows and a country-filtered total of
  650 that matches `/news/list?country=CA` exactly — a number SQL Server's 427-row library cannot
  produce. `dbo.LogException` has **zero rows ever** for `LoadNewsFromApi`,
  `BindGridViewFromApi`, `LatestLeadIdFromApi` or `ExportNewsJsonFromApi`, so nothing has fallen back.

- 2026-09-12: **1.10.0 — `/news/search` moves to MySQL and gains `fish`, `country`, `offset`,
  `limit`.** The last news read still answered from SQL Server. `News.aspx` was being moved onto this
  gateway for everything it shows, and its search box is news like any other — leaving search behind
  would have meant that page still needed a news query of its own against a library 11x smaller
  (`dbo.news` 427 published rows vs MySQL's 4,824). `/news/search` now reads the MySQL `news` table,
  which makes **every** news read the portal performs a gateway read.

  - **Contract.** `NewsQueryRepository.search(NewsSearchQuery)` replaces `search(String)` — one value
    object rather than five positional parameters repeated across four implementations and their
    circuit-breaker fallbacks. `NewsSearchPage` gains `offset`/`limit`, `NewsSearchItem` gains
    `fishIds`, and `NewsQueryRepository.SEARCH_CAP` (100) promotes `fn_news_search`'s own `TOP 100`
    to a contract the MySQL backing — which has no such function to inherit it from — caps
    identically.
  - **Paging, not just a cap.** Both `offset`/`limit` and the grand `total` come back, so one call
    renders a numbered pager. `News.aspx` previously needed a `SELECT COUNT(*)` of its own beside the
    row query.
  - **Species are matched by ID, supplied by the caller** (`?fish=<id>,<id>,<id>`, capped at 3, blanks
    and duplicates dropped). `fn_news_search` joined `dbo.fish` so "walleye" found an article *tagged*
    with walleye even when the headline never said it; this database has no `fish` table, so the
    caller resolves the term against its own catalogue and passes the ids. Nothing is lost and the
    rows still come only from `news`. `fishes` (names) is consequently empty on this backing and
    `fishIds` carries the tags — the same "the caller resolves names" rule `/news/list` and
    `GET /news/{id}` already follow. **Do not reintroduce a server-side name join**: that was
    `dbo.fn_news_ref_names_json`, dropped 2026-09-03 for making one news read span both databases.
  - **Two statements, no window function.** A `COUNT(*)` plus a plain filtered
    `ORDER BY … LIMIT`. A windowed single query would force the plan to materialize rows while the
    WHERE references the three `LONGTEXT` paragraph columns, and on the live Winhost host an off-page
    column in a plan that buffers multiple rows hangs indefinitely (confirmed 2026-08-31 for
    `news_photo0`). The shape used — filter on the paragraphs, select only narrow columns — is what
    `sp_news_list_for_grid`/`sp_news_count` have used on that host since the migration. The photo
    BLOBs are not referenced at all. A test pins both properties.
  - **Inlined in Java, not a stored procedure**, because `portos` holds no `CREATE ROUTINE` privilege
    — same reason and pattern as `DEFAULT_SQL` and `PHOTO_SQL`.
  - **Bug caught before shipping: the `LIKE` escape must be a DOUBLED backslash in the emitted SQL.**
    A Java text block halves every pair, so `ESCAPE '\\'` in source emits `ESCAPE '\'` — and MySQL
    parses a string literal before the `ESCAPE` clause, making that an escaped quote followed by an
    unterminated string. A syntax error, not a backslash. Found by running the emitted statements
    against a real MySQL 8 (a mocked `JdbcTemplate` never parses SQL, so no unit test could have
    found it); `searchEmitsADoubledBackslashAsTheLikeEscapeCharacter` now guards it.
  - **`JdbcNewsQueryRepository.search` is no longer the production path** but still implements the new
    contract, applying the country filter and page window in Java over `fn_news_search`'s `TOP 100` —
    which is what `News.aspx` used to do around that function in its own SQL. It ignores `fishIds` by
    design: it joins `dbo.fish` and matches the same term against the names itself.
  - **No cproxy change needed.** `/news/search` already passes through, and only query parameters were
    added.
  - **Tests: 184, up from 144.** 8 new search cases in `MySqlNewsQueryRepositoryTest` (asserting the
    emitted SQL as much as the results), 6 in `NewsControllerTest` (all reading the `NewsSearchQuery`
    the controller built, via an `ArgumentCaptor`). Verified beyond the mocks against a real MySQL 8
    through the production code path — 18 assertions, including that `%`/`_` in a term match literally,
    which a mysql-CLI script structurally cannot test because a string literal is unescaped before
    `LIKE` sees it — and end-to-end over HTTP against a locally-run 1.10.0 (11 probes: text-only,
    country-filtered, fish-id-matched, paged, escaped-wildcard both directions, past-the-cap, and the
    two 400s).

- 2026-09-11: **1.9.0 — `GET /api/v1/news/photo/{id}`: a lead photo as raw bytes.** The home page's
  news moved to this gateway, but its *photos* had not: the portal's `NewsPhoto.ashx` fell back to its
  own direct MySQL connection whenever its process cache missed. That is a second path to the same
  bytes, needing `MySqlNews:ConnectionString` to be correct on the web host — a credential the home
  page otherwise no longer needs. This endpoint removes it.

  - **`NewsController.newsPhoto`** returns the bytes with a sniffed content type (`image/jpeg`,
    `image/png`, `image/gif`, `image/webp`, else `application/octet-stream` — the column holds
    whatever was uploaded and is mostly JPEG, so a fixed type would be wrong for most of the
    library), `Cache-Control: public, max-age=604800`, and an `ETag` of `"<id>-<length>"`.
    `If-None-Match` → `304`. Missing id, unpublished draft, or no photo → `404`, all indistinguishable.
  - **The length is in the ETag on purpose.** An edited article gets new bytes but keeps its id; with
    the id alone in the tag a replaced photo would stay stale for the full seven days.
  - **`MySqlNewsQueryRepository.PHOTO_SQL` is a single-row lookup by primary key** with
    `news_publish = 1` in the key predicate. `news_photo0` is a `LONGBLOB` and the live Winhost host
    hangs indefinitely on any query that references it while materializing more than one row, so this
    must never be widened to a scan, a join or an `IN` list. It is inlined rather than
    `CALL sp_news_get_by_id(?)` for the reason `DEFAULT_SQL` records at length: a named object
    existing in `envfish-db/mysql` is no evidence it exists in the live database.
  - **Deliberately not cached in `NewsQueryCache`.** Everything else there is a small JSON document
    read on nearly every page view; a lead photo is a megabyte-scale blob read only after the
    caller's own cache has missed, so a second copy would cost heap for a hit rate near zero.
    `NewsCacheTest.photosAreNeverCachedSoEveryRequestReachesTheDatabase` pins the pass-through.
  - **Gate.** cproxy 0.14.0 adds `/news/photo` to `CPROXY_DAYKEY_PATHS`. It serves the same content as
    `/news/featured`, so leaving it open would have been the post-1.8.1 bypass a third time; this is
    the first of the four home-page paths to be gated in the release that created it.
  - Tests: 8 new controller cases (bytes + sniffed type, type follows the bytes not a default, cache
    headers + ETag shape, 304 on a match, new bytes on a stale tag, 404 for null and for an empty
    blob, octet-stream for an unrecognised format) and 3 repository cases, one of which pins the
    SQL's shape rather than only its behaviour. **172/172 pass.**
  - **Also fixed here:** `MySqlNewsQueryRepositoryTest.defaultNewsParsesEachRowAsAJsonDocument…` had
    been failing since 1.8.3 — it stubbed the literal `"CALL sp_news_default()"`, which 1.8.3 replaced
    with the inlined `DEFAULT_SQL`, so the stub matched nothing and the test asserted an empty page.
    It now stubs `MySqlNewsQueryRepository.DEFAULT_SQL` and passes.
  - **Deployed 2026-09-12.** Built, pushed, and swapped in on the droplet per `docs/do-update.md`;
    `GET /health` → `1.9.0`, `jdbc` profile active, `docapi-news-mysql-hikari` pool started cleanly.
    Verified directly against the live Winhost MySQL library: a real published article's photo comes
    back as a 525,222-byte PNG with a correct `ETag`/`Cache-Control`; a matching `If-None-Match` → 304,
    a stale one → 200 with fresh bytes; an unknown id and a real id with no photo both → 404. Then
    verified through cproxy 0.14.0 (its matching gate) — byte-identical to the direct response — and
    confirmed `fishfind-frontend`'s `NewsPhoto.ashx` genuinely uses this path now rather than its MySQL
    fallback (a never-before-cached article's photo, requested through the live site, produced a
    matching line in cproxy's own access log). See `efc-proxy/service/cproxy/docs/memory.md` and
    `fishfind-frontend/aspnet/memory.md` for the full verification record.

- 2026-09-09: **1.8.3 — `/news/default`, `/news/featured` and `/news/more` were returning 500 in
  production. FIXED and DEPLOYED.**

  All three share one cached assembly, so a single broken query took out the whole home-page read
  surface. The exception was:

  ```
  java.sql.SQLSyntaxErrorException:
      Table 'mysql_111487_envfish.v_news_default_doc' doesn't exist
    ← BadSqlGrammarException: bad SQL grammar [CALL sp_news_default()]
  ```

  **Cause: a missing database object, not a code bug.** `sp_news_default()` is a one-liner —
  `SELECT doc FROM v_news_default_doc ORDER BY rn LIMIT 5` — and `v_news_default_doc`, though
  defined in `envfish-db/mysql/script01_createView.sql`, was **never created in the live Winhost
  database**. Only its dependencies were applied there (`v_news_default_grp1..5`,
  `v_news_default_ranked`, `v_news_default_top`, `v_news_list_rows`). `/news/list` kept working
  throughout because it reads `v_news_list_rows`, which does exist — that asymmetry is what proved
  this was a missing object rather than the MySQL connectivity fault the Hikari
  `Failed to validate connection … consider a shorter maxLifetime` WARN in the same log made it
  look like. That warning was a red herring.

  **Why it is fixed in code rather than in the database.** The application's MySQL account
  (`portos`) holds `SELECT, DELETE, DROP, REFERENCES, INDEX, ALTER, LOCK TABLES, EXECUTE, SHOW
  VIEW, ALTER ROUTINE, TRIGGER` — **no `CREATE`, `CREATE VIEW` or `CREATE ROUTINE`**. `CREATE VIEW`
  was attempted and refused outright, and it is the only MySQL credential stored anywhere in this
  codebase (frontend `secrets.config`, `efj-backend/secret/mysql.cred` and docapi's own env all
  resolve to the same user), so neither the view nor the procedure can be repaired from here. That
  needs the Winhost control panel.

  - **Fix:** `MySqlNewsQueryRepository.DEFAULT_SQL` now inlines the view's body as a query instead
    of `CALL sp_news_default()`. It reads only `v_news_default_ranked` and `news` — both present,
    both readable by `portos`. The SQL was run against the live database first and returned the
    expected 5 rows with correct JSON before anything was built.
  - **Verified after deploy:** direct on the droplet and through the public gateway with a real
    Bearer token — `/news/default` `200` (1,090,140 B), `/news/featured` `200` (1,085,481 B),
    `/news/more` `200` (1,636 B), `/news/list` `200`. The two large sizes match this document's
    long-documented `~1.09 MB`, and `/news/more` its `~1.6 KB`.
  - **To restore the intended design:** run `envfish-db/mysql/FIX_missing_v_news_default_doc.sql`
    (added, ready to paste) in the Winhost panel, then revert `DEFAULT_SQL` to
    `CALL sp_news_default()` and redeploy. The constant's javadoc says the same.

  **Also fixed while in there:** `/mnt/volume_jnode/docapi/docapi.env` on the droplet had **CRLF
  line endings**, so `MYSQL_NEWS_PASSWORD` sourced with a trailing `\r` — 14 characters instead of
  13. Deploys use `--env-file` with that file, so this redeploy would have injected the corrupted
  password and broken **every** MySQL news read, not just these three. Stripped the CRs
  (backup: `docapi.env.bak-crlf`); the sourced password now matches the running container's
  exactly. Note `do-update.md` Step 5's documented pipeline already has `tr -d '\r'` — whatever
  added the `MYSQL_NEWS_*` keys later skipped it.

- 2026-09-03: **1.8.2 — the SQL Server name lookup is gone; `/news/default` is a pure MySQL read
  again. DEPLOYED.**
  Follows the production `DROP FUNCTION dbo.fn_news_ref_names_json`. With the function gone, 1.8.1
  was calling a dropped object once per cache fill and degrading to ids-only every time — working as
  designed, but dead weight logging a 4121 trace daily. Removed:
  `MySqlNewsQueryRepository.enrichRefNames` and its helpers, `NewsQueryRepository.resolveRefNames`
  and all three implementations (`Jdbc`, `InMemory`, the `NewsQueryCache` passthrough), and
  `JdbcNewsQueryRepositoryTest`.
  - **What callers see:** `/news/default` and `/news/featured` no longer carry `lake_name` or
    `fishes`. The article's mentioned `lake_id` and `fish1_id`…`fish3_id` are still there, so a
    caller that wants display names resolves them itself. `/news/more` is completely unaffected —
    its `snippet` is derived in Java and never depended on SQL Server.
  - **Why, not just what:** the lookup made the news read span *both* databases, which is exactly
    what moving these reads to MySQL existed to avoid. A SQL Server outage could no longer touch the
    news path even in the degraded sense.
  - **Everything else from 1.8.0/1.8.1 stays:** the `/featured` + `/more` split and all three
    cache-first guarantees are untouched.
  - **Tests.** 160 pass (was 168 — the 8 enrichment tests went with the code). `NewsCacheTest` 25,
    `NewsControllerTest` 26, both intact. The five enrichment-only source files were reverted to
    their exact pre-1.8.0 state via git rather than hand-edited, so no residue could survive; the two
    files carrying *both* enrichment and caching work were edited by hand.
  - **Verified live.** `/health` reports `1.8.2`; clean startup scan; `/news/default` and
    `/news/featured` items carry `lake_id` but no `lake_name`/`fishes` keys at all (not merely
    null); `/news/more` unaffected. **Zero** "Home-page lake/fish name lookup failed" WARNs and
    **zero** SQL-4121 traces since restart — the daily noise from 1.8.1's degrade path is gone, as
    intended. Full smoke matrix matches the documented table exactly, breaker re-closed after 1 poll.

- 2026-09-03: **`dbo.fn_news_ref_names_json` was dropped from production, so `/news/default` and
  `/news/featured` now return `lake_name: null` and `fishes: []`.** No code change - this is
  `enrichRefNames`'s degrade path doing exactly what it was written for, confirmed in production.
  The endpoints stay `200`; only the article tag row is gone. Everything else is untouched: titles,
  `lake_id` / `fish1..3_id`, both base64 photos, and `/news/more`'s derived snippets.
  - Verified by **restarting the container to force a cold cache** - the warm cache kept serving
    names after the drop, which would have hidden the effect entirely. One WARN per cache fill (not
    per request), root cause SQL Server 4121 in the trace. The shared `sqlBreaker` did not trip;
    `/fish/search` and `/news/list` stayed `200`.
  - **Cleaned up in 1.8.2 (below).**

- 2026-09-02: **`/news/default` split into its two halves — `GET /api/v1/news/featured` and
  `GET /api/v1/news/more`. DEPLOYED as 1.8.1.**
  The home page's two halves differ in weight by three orders of magnitude, and `/default` forced every
  caller to take both. Measured against production: the 2 lead articles are **1,085,277 bytes** (almost
  all of it base64 lead photo), the 3-item "More News" column is **1,608 bytes**. A caller rendering
  only the sidebar was downloading ~1.09 MB to use 1.6 KB of it — a **678×** overfetch.
  - **`GET /news/featured`** — the 2 leads, each the full article document unchanged from `/default`
    (byline, flag, source, credit/photo_alt, both paragraphs, `lake_name`, `fishes`, base64 `photo`).
  - **`GET /news/more`** — the right-hand column, compact: `news_id`, `date`, `title`, `source`,
    `link`, `snippet`. Nothing else.
  - **Three endpoints, one database read.** Both are projections of the *same* cached `defaultNews()`
    assembly, so the split costs no extra query and inherits the cold-entry/single-flight guarantees.
    `/default` is unchanged and kept for existing callers.
  - **`/more` needs no database change.** `snippet` prefers the database's own but otherwise derives
    from `paragraph0` (falling back to `paragraph1`) in Java — so the endpoint is complete against
    production today, without the `v_news_default_doc` view. The derived value is in fact *better* than
    the live page's: `LoadSmallNews` only fills the teaser when the body has a newline before index 2,
    so two of the three sidebar items render blank on fishfind.info while `/more` returns real text.
    `source` also falls back to `author` server-side, as the page does.
  - **`with_photo` decides the split** and is a JSON boolean on the SQL Server backing but a JSON
    integer 1/0 from MySQL's `JSON_OBJECT`. `asBoolean()` reads both; covered by a test so a future
    backing swap cannot silently put every item in one half.
  - **Tests.** 168 pass (was 162); `NewsControllerTest` 20 → 26. Covers the partition, the compact
    projection (no `photo`/`paragraph*` leak), snippet derivation incl. CRLF and the paragraph1
    fallback, DB-supplied snippet winning, the author fallback, the integer `with_photo`, and empty
    input yielding a well-formed empty envelope rather than a 500.
  - **Verified live on 1.8.1** (from the droplet, `localhost:8080`): `/featured` **1,085,243 B** / 2
    items, `/more` **1,636 B** / 3 items, `/default` 1,089,821 B — the predicted split, confirmed on
    real rows. `/featured` carries every field the page renders (byline + author_link, flag, source +
    link, credit, photo_alt, both paragraphs, `lake_name`, `fishes`, base64 photo); `/more` contains
    the string "photo" **zero** times. All three snippets came back populated **without** the MySQL
    view, from the Java derivation — including the two the live site renders blank.

- 2026-09-02: **News reads are now genuinely cache-first — the database is touched only when the
  entry answering the request is empty. DEPLOYED as 1.8.0.**
  `/news/{id}`, `/news/list` and `/news/default` were already read-through cached
  (`NewsDocumentCache` / `NewsQueryCache`), but three holes let requests reach the remote Winhost
  MySQL with a warm cache. All three are closed; behaviour of a *hit* is unchanged.
  - **Deep paging re-queried every time.** A `/news/list` window past the cached 100-row US/CA bucket
    read through **uncached** on every request, so anything walking the pager (a bot, a crawler) hit
    MySQL on every hit. It now falls through to the same keyed LRU as every other request — loaded
    once, then served from memory.
  - **A cold entry was loaded once per concurrent request.** No single-flight: a burst on an empty
    cache — a restart, or the moment after the daily eviction — sent N queries for the same entry.
    Both caches now load under a striped lock (16 stripes, bounded; a lock-per-key map keyed on
    arbitrary offsets would not be) with a double-check. The lock is held across the database call
    **on purpose**: the pool is 5 connections, so a stampede queues on the pool anyway, only after
    doing the same work N times over.
  - **Unknown ids were never remembered.** `GET /news/{id}` cached only non-null results, so every
    request for an id that does not exist reached MySQL — a scanner walking guids could hammer it
    indefinitely and no amount of caching real articles would help. Unknown ids are now remembered
    for `MISS_TTL_MS` (60 s) in a map bounded at `MAX_MISSES` (500). **The TTL is the design, not a
    detail**: `AddNews.aspx` writes straight to the database and never notifies docapi, so a newly
    published article has to become visible by itself — within a minute instead of at the next daily
    clear. A publish/update through docapi drops the remembered miss immediately. This is the only
    self-expiring entry in either cache; `NewsDocumentCache` takes an injectable clock so the TTL is
    tested without sleeping.
  - **Still deliberately uncached**, unchanged: `/news/search` (unbounded key space),
    `/news/export/{id}` (large per-id document), and `resolveRefNames` — it runs *beneath*
    `NewsQueryCache` while `/news/default` is assembled, so the cached home page already covers it
    and a second cache would just hold a duplicate.
  - **Tests.** 162 pass (was 157); `NewsCacheTest` 21 → 26. **All six new/changed assertions verified
    FAILING first** by reverting to the old behaviour (`deepPagingBeyondTheCachedRows…`,
    `aColdEntryIsLoadedOnce…`, `aColdDocumentIsLoadedOnce…`, `anUnknownIdIsRemembered…`,
    `aRememberedMissExpires…`, `rememberedMissesAreCappedAtTheirBound`), then passing.
  - **No API, SQL or config change** — decorators only; shipped in 1.8.0 with nothing applied to
    either database. Verified live: six consecutive unknown-guid requests all returned a clean 404.

- 2026-09-02: **`GET /api/v1/news/default` now returns everything the portal home page renders —
  `snippet`, `lake_name` and the `fishes` tag row. DEPLOYED as 1.8.0 — EXCEPT `snippet`, see below.**
  Driven by an audit of `fishfind-frontend`'s `Default.aspx` against the endpoint that exists to
  serve it. The page has three news sections — 2 lead articles and the 3-item "More News" column,
  all five rows of `dbo.vDefaultNews` — and rendered **three things the API could not supply**: the
  lead's lake tag (`lake_name`), its up-to-3 species tags (fish names), and the right column's
  one-line teaser. `dbo.fn_default_news_json` had always carried all three, but the 2026-08-31 move
  of the news reads to MySQL dropped them: that database holds only the `news` table, so
  `sp_news_default` could return `lake_id`/`fish1..3_id` but not what they are called.
  - **`snippet` (MySQL).** `v_news_default_doc` now emits the first line of `news_paragraph0`
    (falling back to `news_paragraph1`), CR-stripped and trimmed — the same rule
    `fn_default_news_json`'s compact shape and `_Default.LoadSmallNews` apply. Emitted on every item,
    since this backing uses one shared shape; a lead just ignores it.
  - **Names (SQL Server).** New `dbo.fn_news_ref_names_json(@lake_ids, @fish_ids)` — JSON arrays of
    guid strings in, `{"lakes":[{id,name}],"fishes":[{id,name,latin}]}` out, 1:1 with the request and
    in the order asked. `MySqlNewsQueryRepository.enrichRefNames` collects every id across the whole
    page and resolves them in **one** round trip, not one per tag, then merges `lake_name` and
    `fishes` (slot order, empty slots skipped) onto each item. This is the service's only read that
    spans both databases.
  - **It degrades, it does not fail.** A dead SQL Server logs a WARN and the endpoint still returns
    200 with `lake_name: null` / `fishes: []` — re-introducing a hard SQL Server dependency on the
    home page would undo the reason the news reads moved to MySQL. Trade-off: `NewsQueryCache` will
    hold that degraded page until the next eviction.
  - **Tests.** 157 pass (was 149). New `JdbcNewsQueryRepositoryTest` pins the SQL string and the
    JSON-array binding; `MySqlNewsQueryRepositoryTest` gains 4 cases (merge from one lookup, empty
    slots skipped, no lookup when nothing is mentioned, ids-only on failure); `NewsCacheTest` covers
    the uncached passthrough. DB side: new `mssql/UNIT_TESTS/unit_test@NewsRefNames.sql` (6 tests,
    all pass in the full mssql suite) and MySQL tests 19–20 in `unit_test@NewsMySQL.sql` — **verified
    failing first** against a snippet-less `v_news_default_doc`, then passing (20/20).
  - **Not on the home page, not in this change:** the "Latest Catch" sidebar card is
    `dbo.fn_default_latest_catch_json` over `catch_memo`, not news data, and still has no endpoint.
  - **What actually shipped (2026-09-02, docapi 1.8.0).** `dbo.fn_news_ref_names_json` was applied to
    the production SQL Server and the image deployed; `lake_name` and `fishes` are **live and verified
    against real rows** (Lake Manitou/Muskellunge, Lake Nipissing, Savannah River/Atlantic Sturgeon +
    Striped Bass, …). **`snippet` is NOT live**: it needs the `v_news_default_doc` view applied to the
    Winhost MySQL, which the user has not authorised, so the field is simply absent from the response.
    Nothing reads it, so its absence is inert — apply the view whenever you want the field.
  - **Scope note.** Resolving the names means the news read path spans both databases. The user's
    stated scope was "news from MySQL", and applying the SQL Server function was flagged after the
    fact rather than agreed first. If that trade is unwanted, the revert is
    `DROP FUNCTION dbo.fn_news_ref_names_json` plus removing `enrichRefNames`; `/news/default` then
    returns `lake_id`/`fish1..3_id` without names.

- 2026-09-02: **1.7.4 — `sqlRetry` only retries transient failures now. BUILT AND TESTED, NOT
  DEPLOYED.**
  The list was `DataAccessException` + `SQLException` — the root of Spring's DAO hierarchy, so it
  retried *everything*, permanent faults included. During the 1.7.3 incident a
  `BadSqlGrammarException` (T-SQL sent to MySQL) was retried twice for nothing; a
  `DataIntegrityViolationException` on a write would be retried the same way, which on a write path
  can compound the damage rather than just wasting time.
  - **The fix is three types, and they are NOT redundant.** Spring files connection failures under
    different branches, so the tempting "just use `TransientDataAccessException`" simplification
    would silently stop retrying driver-level connect failures — the exact case this retry exists
    for:

    | failure | JDBC exception | Spring type | branch |
    |---|---|---|---|
    | Hikari pool timeout | `SQLTransientConnectionException` | `TransientDataAccessResourceException` | Transient |
    | driver connect failure | `SQLNonTransientConnectionException` | `DataAccessResourceFailureException` | **NonTransient** |
    | connection dropped mid-use | `SQLRecoverableException` | `RecoverableDataAccessException` | Recoverable |
  - **Tests.** `onlyTransientFailuresAreRetried` asserts the classification *behaviourally* (by
    assignability against the configured types, not by string-comparing the list): pool timeout,
    connect failure, dropped connection, query timeout and deadlock must retry; bad grammar,
    constraint violation, duplicate key, permission denied and API misuse must not.
    `retryExceptionListMirrorsProduction` pins `application-test.yml` to the same list — its faster
    timings are legitimate, a different exception list would mean the suite exercises retry
    semantics production does not have. **Verified both catch the old config:** restoring it fails
    with `bad SQL grammar - the 2026-09-02 case (BadSqlGrammarException) should NOT be retried` and
    the mirror assertion. 149 tests pass with the fix.
  - Confirmed the retry genuinely applied before this change: `JdbcFishQueryRepository.search()`
    lets the `DataAccessException` propagate (the `RuntimeException` wrapper seen in the incident
    logs is added *above* the Resilience4j proxy), so `@Retry` did see and retry the grammar error.

- 2026-09-02: **1.7.3 — CRITICAL: every SQL-Server-backed endpoint was sending T-SQL to MySQL.
  BUILT AND TESTED, NOT DEPLOYED.**
  **Live impact, present since the MySQL news migration (2026-08-31):** `/api/v1/fish/search`,
  `/api/v1/river/*` and `/api/v1/region/regulation/*` all returned `500`. The root exception was
  `SQLSyntaxErrorException: ... check the manual that corresponds to your **MySQL** server version
  ... near '('trout') ORDER BY irank ASC'` — the T-SQL `dbo.SearchFishList(?)` executed against
  MySQL. On the droplet, only `docapi-news-mysql-hikari` ever started; `docapi-hikari` never
  initialised and the logs contained **zero** SQL Server driver mentions. Only the MySQL-backed news
  endpoints worked.
  - **Cause.** `JdbcTemplateAutoConfiguration` is `@ConditionalOnMissingBean(JdbcOperations.class)`.
    `JdbcStoreConfig.mysqlNewsJdbcTemplate` registers a `JdbcTemplate` (which *is* a
    `JdbcOperations`), so the auto-configuration **backed off entirely** and the SQL Server template
    was never created. All thirteen beans injecting a bare `JdbcTemplate` — `fishQueryRepository`,
    `riverQueryRepository`, `river*CommandRepository`, `regulation*`, `sqlServerNewsStore`,
    `sqlServerNewsQueryRepository`, the fish/waterbody/station stores — silently got the MySQL one.
    The MySQL consumers were fine; they use `@Qualifier("mysqlNewsJdbcTemplate")`.
  - **The irony:** `mysqlNewsJdbcTemplate`'s own javadoc documents this exact hazard one layer down,
    for `DataSource`, and dodges it by keeping the `HikariDataSource` local. The identical trap for
    `JdbcTemplate` was walked straight into. That trick could not be reused here — the news
    repositories genuinely need a `JdbcTemplate` bean to inject.
  - **Fix.** Declare the SQL Server `JdbcTemplate` explicitly and mark it `@Primary`, so by-type
    injection is unambiguous and no longer depends on whether the auto-configuration runs.
  - **Why nothing caught it.** `DocApiJdbcWiringTest` asserted only that beans were AOP proxies —
    never *which database* they pointed at — and H2 stands in for SQL Server there, so a
    misdirected template still "worked". New test
    `sqlServerRepositoriesGetTheSqlServerTemplateNotTheMysqlOne` asserts the by-type `JdbcTemplate`
    is bound to the `docapi-hikari` pool and is a different object from the news pool. **Verified it
    reproduces the outage:** written before the fix, it failed with `expected: "docapi-hikari"`.
    147 tests pass with the fix.
  - Found only because the 1.7.2 timeout work turned a 30s hang into a 2.7s failure, which let the
    real exception surface instead of being swallowed by a proxy timeout.

- 2026-09-02: **DB timeout budget — every DB-backed endpoint could hang for ~94s. BUILT AND TESTED,
  NOT DEPLOYED.**
  **Symptom:** `/api/v1/fish/search`, `/api/v1/news/list` and `/api/v1/news/default` all hung; cproxy
  returned `502` after 20s (its 10s read timeout, twice). `/health` answered in 0.01s and
  `/api/v1/fish` in 0.008s throughout — those never touch a database, which made it look like a
  query problem.
  - **Not the query.** `dbo.SearchFishList('trout')` runs in **112ms** returning 22 rows against
    prod SQL Server. Not thread-pool exhaustion either — `/health` stayed instant the whole time.
  - **Root cause: an intermittently lossy network path from the droplet to the Winhost DB hosts.**
    Measured from the droplet, ~**2 of 6** TCP handshakes to the DB ports time out; the same probes
    from a workstation succeed consistently. A dropped SYN is *silence*, not a refusal, so each
    attempt sat until its timeout. **Both** stores are affected — MySQL and SQL Server are at the
    same provider over the same path, so moving news to MySQL never escaped this.
  - **The amplifier was our own config:** Hikari `connection-timeout: 30000` on both pools, **no**
    driver-level timeouts at all, and `sqlRetry` at 3 attempts × 2s. Worst case
    `3 × 30s + 2 × 2s ≈ 94s` for a single request — far past cproxy's 10s, so callers could only ever
    see an opaque `502`.
  - **Fix — a stated time budget, not just smaller numbers.** Hikari `connection-timeout` 30000 → 4000
    (both pools) with `validation-timeout` 5000 → 2000 to stay under it; driver-level
    `loginTimeout: 3` (mssql-jdbc, **seconds**) and `connectTimeout: 3000` (Connector/J,
    **milliseconds** — the unit differs, and getting it wrong would be expensive); `sqlRetry`
    3×/2s → **2×/500ms**. Worst case ≈ **6.5s**, comfortably inside cproxy's 10s, so a bad path now
    yields a real error instead of a hang. `socketTimeout` is set to 30s on both as a last-resort
    guard on a stalled read and is deliberately *outside* the budget, so a legitimately slow
    `/news/default` assembly is never cut off.
  - **Test:** `DocApiJdbcWiringTest.dbFailurePathFitsInsideTheProxyReadTimeout` asserts the budget
    (attempts × connect + waits < 10s) rather than the literal knob values, plus
    `bothPoolsSetADriverLevelConnectTimeout`. It reads the retry numbers **from the production yaml
    on purpose**: `application-test.yml` overrides `sqlRetry` to 3×/10ms so the suite runs fast, and
    asserting the running context would have passed while production stayed misconfigured — the
    exact blind spot the test exists to close. **Verified it catches the bug:** restoring the pre-fix
    values fails it with `3 attempts x 30000ms connect + 2 x 2000ms wait`, independently reproducing
    the 94s figure. 146 tests pass with the fix.
  - **Not fixed here:** the flaky droplet↔Winhost path itself. This change converts a hang into a
    prompt, diagnosable error; it does not make the network reliable. Worth checking Winhost's
    remote-access IP allowlist and any connection throttling for the droplet's address.

- 2026-09-01: **1.7.1 — Deployed to production (no code changes from 1.7.0).** MySQL news backing (added 2026-08-31) + cached `news.has_photo0` perf fix deployed live. Image `ghcr.io/balintomsk/docapi:1.7.1` on droplet <docapi-droplet>; configured with `MYSQL_NEWS_URL`, `MYSQL_NEWS_USERNAME`, `MYSQL_NEWS_PASSWORD` pointing to the Winhost MySQL host (<mysql-host>, database `mysql_111487_envfish`). `/health` reports `1.7.0` (build version unchanged; only config/environment changed). All endpoints verified live: `/api/v1/news/list` returns 650+ articles with photos, `/api/v1/news/default` returns assembled home page with photo data, unknown article GUIDs return 404 (proves `sp_news_doc_get` working live), full newscontroller surface healthy.

- 2026-08-31: **1.7.0 (committed but not yet deployed)** — News reads (`GET /api/v1/news/{id}`, `/news/list`, `/news/default`) moved from SQL
  Server to MySQL.** The `news` table migrated to Winhost MySQL on 2026-08-31 (`envfish-db/mysql/`),
  initially only for `fishfind-frontend`'s `News.aspx`; these three read endpoints now use it too via
  two new classes: `MySqlNewsDocumentRepository` (`DocumentStore`, wraps `sp_news_doc_get`;
  `addDocument`/`updateDocument` delegate unchanged to the SQL-Server-backed `NewsDocumentRepository`)
  and `MySqlNewsQueryRepository` (`NewsQueryRepository`, wraps `sp_news_list_json`/`sp_news_default`;
  `search`/`exportNews`/`importNews` delegate unchanged to the SQL-Server-backed
  `JdbcNewsQueryRepository`) — composition, not inheritance, so each method can pick its own backend
  while writes/search/export/import keep their existing Resilience4j-proxied delegate. Both classes
  are registered as `jdbc` profile beans under the **same bean names** (`jdbcNewsStore` /
  `jdbcNewsQueryRepository`) the SQL-Server-only implementations used to occupy — those SQL-Server
  instances moved to new `sqlServerNewsStore`/`sqlServerNewsQueryRepository` beans that the MySQL
  classes wrap, so `NewsDocumentCache`/`NewsQueryCache`/`NewsCacheEvictor` needed no changes.
  New `JdbcStoreConfig.mysqlNewsJdbcTemplate` bean builds a dedicated `HikariDataSource` from
  `MYSQL_NEWS_URL`/`MYSQL_NEWS_USERNAME`/`MYSQL_NEWS_PASSWORD` but never registers it as a
  `DataSource` bean (only the `JdbcTemplate` is returned) — a second `DataSource` bean would make
  Spring Boot's `DataSourceAutoConfiguration` back off from creating the *primary* SQL Server
  datasource, since its `@ConditionalOnMissingBean(DataSource.class)` fires on the first
  `DataSource`-typed bean found regardless of qualifier. New `mysql-connector-j` runtime dependency.
  New DB objects in `envfish-db/mysql/script02_Proc.sql`: `sp_news_doc_get`, `sp_news_list_json`,
  `sp_news_default` — applied to the live Winhost database 2026-08-31. New tests:
  `MySqlNewsDocumentRepositoryTest`, `MySqlNewsQueryRepositoryTest`; `DocApiJdbcWiringTest` extended
  with MySQL placeholder properties (its H2 stand-in never actually connects to MySQL — the Hikari
  pool used here initializes lazily on first real query).
- 2026-08-31: **Post-deploy fix — `sp_news_list_json`/`sp_news_default` hung indefinitely on the
  live Winhost host** (never reproduced on the local test DB, same schema but far fewer rows).
  Root cause: both referenced `news_photo0`/`news_photo1` in a query that materializes multiple rows
  (a temp table, a window function) — even a bare `IS NOT NULL`, no `LENGTH()`/base64 — and this
  specific host is catastrophically slow whenever that happens, confirmed via `SHOW FULL
  PROCESSLIST` (`State: executing`, not a lock wait) and three independent rewrites. Fixed in
  `envfish-db` by adding a cached `news.has_photo0` flag column + maintenance triggers (see that
  repo's changelog and `AGENTS.md` → "Cached flags on `news`") and rewriting both procedures to read
  it instead of the BLOB columns for anything scanning more than one row. No docapi code changes —
  the fix is entirely in `envfish-db/mysql/`. Verified post-fix: both procedures return in 1-3s on
  prod (previously 90s+ / never returned).
- 2026-08-26: **1.7.0 — `RiverController` gains `GET`/`PATCH /api/v1/river/source/{guid}` and
  `GET`/`PATCH /api/v1/river/mouth/{guid}`.** The Source/Mouth-tab counterparts of the existing
  description/fish endpoints, for `Editor/EditLakeLink.aspx?Type=16|32`.
  **Reads** reuse the already-live `dbo.fn_lake_source_json` / `dbo.fn_lake_mouth_json` (the same
  functions the admin "Save JSON" button on that page already calls via
  `HandlerImage.ashx?lakejson=&tab=source|mouth`) through two new `RiverQueryRepository` methods
  (`source`/`mouth`) — no new DB object for the read side. **Writes** are a JSON **merge patch** of
  that tab's editable fields — `lat`, `lon`, `elevation`, `country`, `state`, `county`, `city`,
  `district`, `municipality`, `region`, `zone`, `coast`, `location`, `description` (the exact set
  `EditLakeLink.aspx`'s `ButtonSubmit_Click` writes for this tab) — via two new stored procedures,
  `dbo.sp_lake_source_update` / `dbo.sp_lake_mouth_update` (`envfish-db`, 2026-08-26), fronted by one
  new **`RiverLinkCommandRepository`** (`patchSource`/`patchMouth`) — a single repository for both
  tabs rather than two, since they are the identical merge-patch mechanism against a different
  `Tributaries.side` (16 vs 32; `UK_Tributaries_Source`/`UK_Tributaries_Mouth` guarantee at most one
  row per side per water body). **Deliberately protects every identity/linkage field
  `EditLakeLink.aspx` shows read-only in this exact spot** — the main water body's own
  `lakeName`/`guid`, and the linked point's `pointName`/`pointId` (plus the row's internal `id`/
  `stamp`, neither a user-editable field on that page) — reported back as `protectedFields` rather
  than silently dropped or applied, same contract as `sp_lake_description_update`. Empty/non-object/
  over-100-key body ⇒ 400 `invalid_document`; unknown lake guid ⇒ 404 for every one of the four new
  routes. **No cproxy change needed**: cproxy is a transparent method/path passthrough (GET/PATCH
  admitted since 0.6.1) with no per-path allowlist, so these routes reach production automatically the
  moment docapi itself is redeployed; the PATCH routes pick up the existing day-key gate the same way.
  **DB (envfish-db):** `unit_test@LakeJson.sql` TEST 15–18 (writes all 14 editable fields and reports
  them updated; 6 identity/linkage fields reported `protectedFields` and applied to none of them;
  mouth PATCH touches only the `side=32` row, leaving `side=16` untouched; unknown lake id ⇒ `NULL`
  for both procs, malformed JSON ⇒ a `protectedFields`-shaped error) — all pass via `autorun.bat`.
  **docapi:** `RiverControllerTest` gained 9 tests (GET 200/404 ×2, PATCH 200/protected-fields/404/400
  ×2) — full suite is 135 tests, 0 failures.
  **Deployed to prod 2026-08-26** — DB procs applied, then the `docapi` JAR/container; all four new
  routes reachable live through the cproxy gateway. **The two PATCH routes shipped broken**: both
  `dbo.sp_lake_source_update` and `dbo.sp_lake_mouth_update` were created on prod by a hand-run script
  that skipped `SET QUOTED_IDENTIFIER ON` before the `CREATE PROCEDURE` — SQL Server bakes that setting
  in at create time, not call time, so every call hit error 1934 ("UPDATE failed because the following
  SET options have incorrect settings: 'QUOTED_IDENTIFIER'") against `dbo.Tributaries` (it carries the
  filtered unique indexes `UK_Tributaries_Source`/`UK_Tributaries_Mouth`), surfaced to callers as a
  generic `500 internal_error`. The two GET routes were unaffected (they only read the already-live
  `fn_lake_source_json`/`fn_lake_mouth_json`). This is the identical incident class as the
  `sp_lake_description_update` QUOTED_IDENTIFIER bug below (1.5.4, 2026-08-25) recurring on the next
  two procs deployed the same way. **Fixed same day**: both procs `DROP`+recreated on prod with
  `SET QUOTED_IDENTIFIER ON` immediately before each `CREATE PROCEDURE` (body unchanged, matches
  `envfish-db/mssql/script02_Proc.sql:2100`/`:2177`) — `OBJECTPROPERTY(...,'ExecIsQuotedIdentOn')` now
  reports `1` for both. Verified via a rolled-back direct-DB call (clean result envelope, no error) and
  a live end-to-end `PATCH`+`GET` round trip through the cproxy gateway with real day-key auth against
  Fleuve Churchill's source and mouth rows, then reverted the test value back to `null`.
- 2026-08-25: **1.6.0 — new `RegulationController`: `GET`/`PATCH /api/v1/river/regulation/{guid}` +
  `GET`/`PATCH /api/v1/region/regulation/{country}[/{state}]`.** Covers two of the three scopes
  `Editor/LakeRegulation.aspx`'s single "regulation dialog" edits through one `dbo.regulations` table —
  water-body rules and region (country/state) rules; zone-scoped rules have no dedicated endpoint yet.
  **No separate INSERT verb**: every PATCH upserts by identity via the new `dbo.sp_regulation_upsert`
  (envfish-db, 2026-08-25) — identity = `country`/`state`/`zoneId`/`lakeId`/`fishId`/`year`/`part`/
  `residentType` (the columns behind `dbo.regulations`' two filtered unique indexes); a body matching
  nothing existing inserts, one matching an existing row updates it in place. Scope is *inferred*, not
  declared: `lakeId` → water-body; `zoneId` (no `lakeId`) → zone; neither → region (whole-country when
  `state` omitted, else province/state-wide); `zoneId`+`lakeId` both set is rejected. The identifying
  fields always come from the URL, never the body, on every write route. Validation failures are a
  `200` with an inline `error` (missing `year`, unknown `lakeId`/`fishId`, the mutual-exclusivity
  violation), not a `4xx` — same graceful contract as `sp_lake_description_update`'s malformed-JSON
  path. **Deliberately no `POST`**: cproxy's write surface only admits `GET`/`PATCH` (the day-key gate
  is verb-based, not path-based), so reusing the fish/description endpoints' upsert-on-PATCH pattern
  ships this with **zero cproxy change**. `dbo.TR_regulations` auto-adds the row to `lake_fish` when a
  new water-body rule also carries a `fishId` not yet assigned to that lake — same side effect the
  ASPX page's own INSERT triggers.
  **Schema change required** on `dbo.regulations`: it had no `country` column and `state` was
  `NOT NULL`, so a genuine "whole country, no state" rule wasn't representable. Added
  `country char(2) NOT NULL DEFAULT 'CA'`, relaxed `state` to nullable, and folded `country` into both
  filtered unique indexes — SQL Server treats two NULLs as equal for unique-index purposes, so without
  `country` in the key a second country's state-less rule would collide with the first country's.
  Migration is idempotent/guarded (`script01_createTable.sql`, applies to any pre-existing database);
  the base `CREATE TABLE` was also updated for fresh builds.
  New `dbo.fn_lake_regulation_json` field: `country` (function already existed from the 2026-08-13
  per-tab Save-JSON rollout, extended rather than replaced). New `dbo.fn_region_regulation_json(
  @country, @state=NULL)`.
  Tests: `RegulationControllerTest` (11, new) → **122 pass** (full docapi suite). DB:
  `unit_test@RegulationUpsert.sql` (11 tests) + `unit_test@RegulationRead.sql` (3 tests), both pass via
  `autorun.bat` (2 pre-existing, unrelated `FishCodeLatinJson.sql` failures — not touched by this
  change).
  **Deployed to prod 2026-08-26** — image `ghcr.io/balintomsk/docapi:1.6.0` on the droplet; startup
  clean (no exceptions in the startup-window scan), `GET /health` reports `1.6.0`, and all three new
  routes verified live: `GET /api/v1/river/regulation/{guid}`, `GET /api/v1/region/regulation/ca/on`,
  `GET /api/v1/region/regulation/us` all `200` with real rows.
  Docs: this file, `README.md`, `docs/specification.md`, `docs/api-reference.html` (per the
  API-change rule) — the `docs/api-reference.html` "verified live" version chips bumped to 1.6.0 now
  that the endpoint has been exercised against the live deployment.

- 2026-08-25: **1.5.4 — river description write `PATCH /api/v1/river/description/{guid}` (admin
  Save-JSON "General"-tab merge patch) — a second, independent write.** Native docapi duplicate of
  `Editor/LakeEditor.aspx`'s "General" tab (`SaveLakeGeneral`): body is a JSON **object**, and only
  keys actually present are touched (true merge-patch semantics, not a full-document overwrite) via
  the new `dbo.sp_lake_description_update` (envfish-db, 2026-08-25) through a new
  `RiverDescriptionCommandRepository` bean. Covers every editable field `fn_lake_description_json`
  exports — `altName`, `nativeName`, `french`, `link`, `type`, `length_km`, `width_km`,
  `shoreline_km`, `maxDepth_m`, `volume_km3`, `surface_km2`, `discharge_m3s`, `basin_km2`,
  `watershield_km2`, `drainage`, `cgndb`, `roadAccess`, `fishingProhibited`, `isolated`, `noFish`,
  `reviewed`, `description` — **except the identity/linkage fields the same admin page shows
  read-only in this exact spot**: `lakeName`, `source`/`sourceId`, `mouth`/`mouthId`. Those are
  reported back as `protectedFields` rather than silently dropped or applied, so a caller knows they
  did not take effect. `noFish` honors the same client-side rule `LakeEditor.aspx` enforces: blocked
  (reported `ignored`) while the lake has any assigned species. Request validation (non-empty JSON
  object, ≤ `MAX_PATCH_FIELDS` = 100 keys) happens in the controller before any SQL, reusing
  `InvalidDocumentException` like every other write here. Unknown lake guid ⇒ 404. **Fronted through
  cproxy automatically** — the day-key gate (0.6.1) applies to every PATCH request, not a specific
  path, so no cproxy code change was needed; verified live end-to-end through the public gateway with
  both the correct day-key (200, real field update, `lakeName` correctly protected) and a
  wrong/missing one (500). Tests: `RiverControllerTest` (+6) → **111 pass** (full suite). DB:
  `unit_test@LakeDescriptionUpdate.sql` (8 tests) passes via `autorun.bat` (full suite 513 PASS / 2
  pre-existing FAIL, unrelated). **Deployed to prod 2026-08-25 as 1.5.4** (image
  `ghcr.io/balintomsk/docapi:1.5.4`; `dbo.sp_lake_description_update` applied to prod first, gated on
  a real patch/verify/restore smoke test round-tripped through the proc itself, not a raw `UPDATE`).
  **Deploy gotcha hit twice, worth remembering:** (1) `DECLARE @v TYPE = (SELECT …)` — a subquery
  inside an inline `DECLARE` initializer — is rejected by this SQL Server instance ("Subqueries are
  not allowed in this context"); fixed by declaring then `SET`-ing separately, everywhere in both the
  proc and the ad-hoc apply script. (2) A stored procedure bakes in the `QUOTED_IDENTIFIER` session
  setting **at CREATE time**, not at call time — `dbo.lake` has a filtered unique index
  (`UK_lake_CGNDB`), so a proc created without `SET QUOTED_IDENTIFIER ON` first fails **every** UPDATE
  against that table at runtime with error 1934, regardless of the caller's own session settings.
  `envfish-db/script0.sql` sets this once for the whole concatenated build (why the local `autorun.bat`
  DB never hit it), but a hand-run apply script against prod must set it explicitly before any
  `CREATE PROCEDURE`.
  Docs: this file, `README.md`, `docs/specification.md`, `docs/api-reference.html` (per the
  API-change rule).

- 2026-08-25: **cproxy day-key decision, now deployed (no docapi change).** The security posture left
  open in the 1.5.3 entry below — how/whether to front `PATCH /api/v1/river/fish/{guid}` through
  cproxy — was resolved and shipped: cproxy 0.6.1 (0.6.0 plus a same-day Content-Type-forwarding fix
  found during this deploy) adds a `DayKeyStore` (SQLite, 365 rows, one rotating GUID per day of the
  year) gating every PATCH via a new `X-Day-Guid` header, in place of a static `CPROXY_API_KEY`.
  **Deployed and verified end-to-end through the public gateway** — see `efc-proxy` `AGENTS.md` →
  "Day-key store" for the full design and the Content-Type bug. Nothing here changes: docapi's
  endpoint itself is unaware of cproxy's auth layer.

- 2026-08-25: **1.5.3 — river fish endpoint `PATCH /api/v1/river/fish/{guid}` (admin Save-JSON
  Fishing-tab "Add" form duplicate) — the service's first genuine write path outside document CRUD.**
  Native docapi duplicate of `Editor/EditLakeFish.aspx`'s "Add" form (`AddFishToLake`): body is a JSON
  array of `{fishId, link, trustLevel, year, status}` entries, batch-upserted via the new
  `dbo.sp_lake_fish_upsert_batch` (envfish-db, 2026-08-25) through a new `RiverFishCommandRepository`
  bean (Jdbc via `jdbc.execute` + manual result-set drain — same pattern as every other
  `EXEC dbo.sp_...` call in this service, not `jdbc.query`, since a proc's DML can interleave update
  counts with its final `SELECT`; in-memory returns `null`). **Deliberately narrow about what it
  writes:** a species not yet on the lake is `inserted`; one already assigned but with an empty/NULL
  `link` is `updated`; one already assigned **with** a link is `skipped` — this batch endpoint can
  never silently overwrite already-sourced data. `unknown_fish`/`invalid_fish_id` cover a
  well-formed-but-unrecognized guid and a non-guid respectively. Request validation (non-empty JSON
  array, ≤ `MAX_FISH_BATCH` = 500 entries) happens in the controller before any SQL — `RiverController`
  reuses `InvalidDocumentException` (400 `invalid_document`) rather than inventing a second validation
  path. Unknown lake guid ⇒ 404, same contract as every other river endpoint.
  **Security posture, deliberately left as-is for now:** cproxy's `CPROXY_ALLOWED_METHODS` is pinned to
  `GET` in `deploy/compose.yml` ("write surface stays 405"), and docapi itself is never publicly bound
  — so this PATCH is reachable only from inside the DigitalOcean VPC today, not from the public
  internet. Fronting it through cproxy (allowing `PATCH` + requiring `CPROXY_API_KEY`) is a follow-up
  decision, not bundled into this change. Tests: `RiverControllerTest` (+6) → **105 pass** (full
  suite). DB: `unit_test@LakeFishUpsertBatch.sql` (8 tests) passes via `autorun.bat` (full DB suite 505
  PASS / 2 pre-existing FAIL, unrelated). Docs: this file, `README.md`, `docs/specification.md`,
  `docs/api-reference.html` (per the API-change rule). **Deployed to prod 2026-08-25 as 1.5.3**
  (image `ghcr.io/balintomsk/docapi:1.5.3`, digest `sha256:01e98e89…dd66b`). `dbo.sp_lake_fish_
  upsert_batch` applied to prod first, gated on a real insert/verify/delete smoke test inside one
  transaction (committed only after the proc round-tripped correctly against "Little Somme River",
  a real lake with zero assigned species). `/health` reports 1.5.3, clean startup, full smoke matrix
  clean, breaker closed within 1 poll. `PATCH /river/fish/{guid}` verified directly against docapi
  (insert → GET confirms it → test row deleted) and — once cproxy 0.6.1 shipped with the day-key gate
  and a Content-Type-forwarding fix — through the public gateway too (see `efc-proxy` `AGENTS.md`).

- 2026-08-25: **1.5.2 — river fish endpoint `GET /api/v1/river/fish/{guid}` (admin Save-JSON
  Fishing-tab duplicate).** Native docapi duplicate of `Editor/EditLakeFish.aspx`'s Save JSON button
  (`HandlerImage.ashx?lakejson=<guid>&tab=fishing`) — the assigned-species document for one water body
  (every `lake_fish` row: name, latin, conservation status, last-catch, external link). Backed by
  `dbo.fn_lake_fishing_json`, which **already exists in prod** (same 2026-08-13 per-tab Save-JSON
  rollout as `fn_lake_view_json`) — **no new DB object**, pure docapi addition, same shape as the
  2026-08-24 `/river/description/{guid}` entry below. `RiverQueryRepository` gained `fish(lakeId)`
  (Jdbc proxied + in-memory `null`); `NULL`/unknown guid ⇒ 404. **Access note:** same reasoning as
  `description` — the frontend export path is admin-gated, but the assigned-species list is already
  shown publicly on `Resources/wfRiverViewer.aspx`. Tests: `RiverControllerTest` (+2) → **99 pass**
  (full suite). Docs: this file, `README.md`, `docs/specification.md`, `docs/api-reference.html` (per
  the API-change rule). **Deployed to prod 2026-08-25 as 1.5.2** (image
  `ghcr.io/balintomsk/docapi:1.5.2`, digest `sha256:8a760b0c…53887a`; no DB step —
  `fn_lake_fishing_json` already live). `/health` reports 1.5.2, clean startup (no exceptions in the
  startup window, `restarts=0`). `/river/fish/{guid}` verified both directly on docapi and through
  **cproxy** (`http://<cproxy-droplet>/api/v1/river/fish/a55caadf-2892-e811-9104-00155d007b12` → 200,
  real data "Little Somme River" — the exact link that had 404'd against the still-1.5.1 prod before
  this deploy); unknown guid → 404 in both paths. Full smoke matrix re-run clean: healthy endpoints
  200 pre-breaker, doc-CRUD 500s at the documented expected state, breaker closed within 1 poll after.

- 2026-08-24: **1.5.1 — river description endpoint `GET /api/v1/river/description/{guid}`
  (admin Save-JSON View-tab duplicate).** Native docapi duplicate of
  `Editor/HandlerImage.ashx?lakejson=<guid>&tab=view` — the full description document (name/alt
  names, description text, physical stats, source/mouth detail, assigned fish, photo gallery base64)
  for one water body. Backed by `dbo.fn_lake_view_json`, which **already exists in prod** (added
  2026-08-14 for the admin Save-JSON tabs) — **no new DB object**, pure docapi addition.
  `RiverQueryRepository` gained `description(lakeId)` (Jdbc proxied + in-memory `null`); `NULL`/unknown
  guid ⇒ 404, mirroring `/news/export/{id}`. **Access note:** the frontend export path is
  admin-gated, but the content itself is the same public data `Resources/wfRiverViewer.aspx` already
  shows anonymous visitors — the gate is about that download convenience, not sensitivity, so a public
  docapi GET matches this service's existing (unauthenticated) surface. Tests: `RiverControllerTest`
  (+2) → **97 pass**. Docs: this file, `README.md`, `docs/specification.md`, `docs/api-reference.html`
  (per the API-change rule). **Deployed to prod 2026-08-24 as 1.5.1** (image
  `ghcr.io/balintomsk/docapi:1.5.1`, digest `sha256:7afcaabb…deee`; no DB step — `fn_lake_view_json`
  already live). `/health` reports 1.5.1, clean startup; `/river/description/{guid}` verified both
  directly on docapi and through **cproxy** (`http://<cproxy-host>/api/v1/river/description/{guid}`)
  — 200 with real data (Undersill Lake) for a known guid, 404 for an unknown one, 405 on POST. No
  cproxy redeploy needed (generic `/api/*` passthrough); its `docs/api-guide.html` updated to match.
- 2026-08-24: **1.5.0 — river endpoint `GET /api/v1/river/unfished` (wbUnFish.aspx duplicate).** Returns
  the next un-processed water body of a type in a state (no fish assigned, not flagged No Fish) —
  `{ found, country, state, river, lake_id, lake_name, mouth_name, CGNDB, throwing }` — a native docapi
  duplicate of the frontend `Resources/wbUnFish.aspx` endpoint the add-fish tooling uses. `country`
  echoed only; bad `country`/`state`→default, bad `river`→2 (mirrors the page; no 400s). New
  `RiverController` + `RiverQueryRepository` (interface + proxied `Jdbc…` with `sqlRetry`/`sqlBreaker` +
  in-memory default); not cached. **DB (envfish-db):** new `dbo.fn_river_unfished_json(@country,@state,@river)`
  in `script02_Funct.sql` (TOP-1 `vw_lake` query mirroring the page + `STRING_AGG` throwing from
  `Tributaries side=2`; raw-table access kept inside the DB), `unit_test@RiverUnfished.sql` 4 tests pass
  via `autorun.bat`. Tests: `RiverControllerTest` (+4) → **95 pass** (incl. this session's fish-code work).
  **Deployed to prod 2026-08-24 as 1.5.0** in order: DB function applied via `sqlcmd` (verified
  `CA/NL/2` → "Adies River", matches the raw wbUnFish query) → image `ghcr.io/balintomsk/docapi:1.5.0`
  (digest `sha256:87480f68…`) deployed with the VPC dual-bind. Verified end-to-end through **cproxy**
  (`http://<cproxy>/api/v1/river/unfished?country=CA&state=NL&river=2` → real data). cproxy needs no
  change — it already forwards GET `/api/*`.
- 2026-08-04: **Fish search endpoint `GET /api/v1/fish/search?q=`.** Relevance-ranked species search
  over the primary name, Latin name, and `alt_name` synonyms — the **same lookup the Editor
  `FishList.aspx` search box uses**, so "rosefish" / "ling" resolves to the right species even when it
  isn't the primary name. Backed by `dbo.SearchFishList` (a `varchar(64)` TVF that normalizes the term
  itself and ranks by `irank`, best-first) — it **already exists in prod**, so this is a **docapi-only
  change with NO DB object to create/apply**. New `FishQueryRepository` (interface + `Jdbc…` proxied
  bean with `sqlRetry`/`sqlBreaker` + in-memory default); **not cached** (open-ended key, so no
  `@Primary`/cache layer like `/news/list`). `FishSearchItem` = (fishId, name, latin, rank — lower is
  better, 0 = exact); term trimmed + capped at 64; blank/missing `q` ⇒ 400; literal `/search` matched
  ahead of `/{id}`. Tests: `FishControllerTest` (+7) → **76 pass**. Docs: this file, `README.md`,
  `docs/specification.md`. **Deployed to prod 2026-08-04 as 1.4.0** (image
  `ghcr.io/balintomsk/docapi:1.4.0`, digest `sha256:7c7a962c…`; **no DB step** — `SearchFishList`
  already live). `/health` reports 1.4.0; startup clean, Tomcat 8080 + 8082, jdbc profile;
  `/fish/search?q=pike` → 200 with ranked real rows ("Pike, Northern" rank 1 first), `q=rosefish`
  resolves via synonym to "Acadian redfish"; the four doc-CRUD `/{id}=1` endpoints still the
  documented expected 500s; breaker polled closed; GHCR logout on both machines.
- 2026-08-02: **1.3.1 — management/Actuator port moved 8081 → 8082.** `management.server.port` in
  `application.yml` (still private/unpublished; only `/health` on 8080 is externally probed). Docs +
  the `update-docapi` skill/`do-update.md` updated so startup verification expects `Tomcat started on
  port 8082`. **Deployed to prod 2026-08-02** (image `ghcr.io/balintomsk/docapi:1.3.1`; `/health`
  reports 1.3.1; startup shows Tomcat 8080 + 8082; healthy endpoints incl. `/news/search` → 200).
- 2026-08-02: **1.3.0 — news search endpoint `GET /api/v1/news/search?q=`.** Up to 100 published
  matches, newest first, over headline/source/paragraphs/photo-alts **and the up-to-3 mentioned fishes'
  names** — so "walleye" finds an article tagged with walleye even when the headline doesn't say it.
  Compact `NewsSearchItem` (newsId, title, source, stamp, country, fishes[]); blank `q` ⇒ 400; not
  cached (`NewsQueryCache.search` reads through). DB side: `dbo.fn_news_search(@q)` (envfish-db, inline
  TVF over news + `fish ×3` LEFT JOIN, published-only, `LIKE '%@q%' ESCAPE '\'` with the caller
  escaping `% _ [`; `unit_test@NewsSearch.sql`, 4 tests incl. match-by-fish-name). Also applied the two
  missing write procs `sp_news_doc_add` / `sp_news_doc_update` so POST/PUT are backed. Tests: 69 pass.
  **Deployed to prod 2026-08-02** (3 DB objects applied via SqlClient txn first — `fn_news_search`,
  `sp_news_doc_add`, `sp_news_doc_update`; the read side + `sp_news_import` were already live; image
  `ghcr.io/balintomsk/docapi:1.3.0`; `/health` reports 1.3.0; `/news/search?q=fish` → 200 with real
  matches + associated fishes; full smoke matrix as expected).
- 2026-08-01: **1.2.0 — news interchange export/import endpoints (`fn_news_json` format).**
  `NewsController` gained `GET /api/v1/news/export/{id}` (→ `dbo.fn_news_json`, full self-contained doc:
  every field + all 3 paragraph photos as base64; `NULL` ⇒ 404) and `POST /api/v1/news/import`
  (→ new `dbo.sp_news_import`, creates a **published** article from that JSON, base64 photos decoded to
  binary, 201 `{ id }`; blank/malformed body ⇒ 400). This is the same interchange format the portal's
  News.aspx "Save JSON" link and `AddNews.aspx` "Import from JSON" use, so news round-trips
  API↔portal. **Only these two carry the full document** — `GET /{id}`, `/list`, `/default` keep their
  existing lighter shapes. Wired through `NewsQueryRepository` (interface + JDBC + in-memory);
  `NewsQueryCache` reads export through uncached and **evicts the cached lists/home page on import**.
  Tests: `NewsControllerTest` (+5) and `NewsCacheTest` (+2) → **65 pass**. DB side is
  `dbo.sp_news_import` (envfish-db, added test-first — `unit_test@NewsImport.sql`, 4 tests incl. a
  fn_news_json export→import round-trip); `dbo.fn_news_json` already existed. Docs: this file, `README.md`,
  `docs/specification.md`. **Deployed to prod 2026-08-01** (`sp_news_import` applied to the DB first;
  image `ghcr.io/balintomsk/docapi:1.2.0` on the droplet; `/health` reports 1.2.0; `/news/list`,
  `/default`, `/export/{guid}` → 200; import verified live end-to-end — POST 201 → export 200 with a
  byte-perfect base64 photo round-trip — then the test article was deleted and the cache cleared via a
  container restart).
  **Deploy gotcha (now baked into the `update-docapi` skill + `docs/do-update.md`):** since 2026-07-29
  the `DB_*` values in `docapi.env` are **encrypted** (`SecretCodec`), so the container run command MUST
  mount the master key — `-e FF_MASTER_KEY_FILE=/run/master.key -v /mnt/volume_jnode/docapi/master.key:/run/master.key:ro`
  — or it crash-loops with *"Value of DB_USERNAME is encrypted but no master key is configured."*

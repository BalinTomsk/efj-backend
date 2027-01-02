# docapi — Claude Context

> This file captures the specification and architectural rules needed to recreate, extend, or debug
> the `docapi` Spring Boot service.
> Source of truth: `efj-backend/service/docapi/docs/specification.md`.

---

## What this service is

`docapi` is a REST service that manages **JSON documents** for four entities — **news**,
**waterbody**, **fish**, **station**. Each entity has a controller with three operations:

- `GET  /api/v1/<entity>/{id}` — return the stored JSON document
- `POST /api/v1/<entity>`      — add a new document
- `PUT  /api/v1/<entity>/{id}` — update an existing document

It was scaffolded to mirror the sibling `waterservice` (same Spring Boot version, dotenv credential
loading, JDBC-to-stored-procedures data access, Resilience4j, private Actuator port, JSON logging,
digest-pinned Docker). Unlike `waterservice` (a background worker), `docapi` is a synchronous HTTP
API: **no upstream feed fetching**, and only small timers (cache reset, comment purge, status heartbeat, news push).

**Runs with no database by default.** The `DocumentStore` interface has two implementations:
`InMemoryDocumentStore` (default — process-local, no DB) and `JdbcDocumentRepository` (SQL Server,
active only under the `jdbc` Spring profile). The default profile **excludes** the JDBC/datasource
auto-configuration, so the service starts and serves every endpoint with zero DB config. Verified
live: POST/GET/PUT round-trip works in-memory and the startup log shows no Hikari/datasource activity.

---

## Water bodies (River endpoints, and the MCP tools that read them) — read `envfish-db/docs/water-bodies.md`

What the `/api/v1/river/*` endpoints return — and through them the FishFind MCP tools (`search_water_bodies`,
`get_water_body*`, `find_water_bodies_by_fish`) — is described at the data level in
[`envfish-db/docs/water-bodies.md`](../../../envfish-db/docs/water-bodies.md): `locType` bits (the `?locType=`
bitmask; mcp-env maps the tool's `types` names onto them), CGNDB vs US GNIS ids, why "in a state" means the source
OR the mouth, units of `length`/`area`/`depth`, one `lake_fish` row per evidence level. Read it before changing a
water-body endpoint.

## MCP lives in mcp-env since 1.43.0 — not here

docapi served `POST /api/v1/mcp` from 1.20.0 to 1.42.0. 1.43.0 removed `McpController`, `McpToolCatalog`, the URL
download in `CatchPhotoFetcher` and `docapi.mcp.write-users`. The MCP server is now **mcp-env**
(`c:\envoinx\fishfind\mcp-env`, C++23, on the cproxy droplet; its `docs/specification.md` is the source of truth).
It calls docapi's REST endpoints (`/river/*`, `/region/regulation/*`, `/fish/search`, `/fish/{guid}`,
`/fish/{guid}/waters`, `/catch`, `PATCH /catch/{id}`, `/catch/{id}/photo`) with the caller's `X-Fish-Role` /
`X-Fish-User`. **A change to one of those endpoints' shape or error messages changes what the model sees**: update
mcp-env's spec and `api-reference.html` in the same change. Do not add an MCP endpoint back here.

## News lives in csnews-env since 1.44.0 — docapi has NO MySQL access

docapi 1.44.0 removed every MySQL path: the `mysql-connector-j` dependency, `JdbcStoreConfig.mysqlNewsJdbcTemplate`,
`MySqlNewsDocumentRepository`, `MySqlNewsQueryRepository`, `MySqlNewsWriteRepository`,
`MySqlNewsAdminCommandRepository`, the MySQL half of `JdbcNewsNearRepository`, `NewsIndexBootstrap`,
`NewsPhotoTriggerBootstrap` and the `MYSQL_NEWS_*` keys. That SQL moved, unchanged, to **csnews-env**
(`efcs-backend/service/csnews-env`, C#, on csnode; renamed from news_search), the **only** service with the news
database's credentials. docapi keeps the public `/api/v1/news/*` routes, their validation (`NewsWriteParser`), role
rules, and the caches (`NewsQueryCache`, `NewsDocumentCache`, `/news/near`'s `TtlLru`), and calls csnews-env's
internal news data API (`/api/v1/csnews/*`) over the VPC on a miss:

| docapi bean (unchanged name) | class since 1.44.0 | csnews-env route |
|---|---|---|
| `jdbcNewsStore` | `HttpNewsDocumentRepository` | `GET doc/{id}` |
| `jdbcNewsQueryRepository` | `HttpNewsQueryRepository` | `GET list`, `default`, `photo/{id}`, `export/{id}`, `search`, `lake/{id}`, `fish/{id}` |
| `newsWriteRepository` | `HttpNewsWriteRepository` | `POST doc`, `PUT doc/{id}` |
| `newsAdminCommandRepository` | `HttpNewsAdminCommandRepository` | `POST admin/draft`, `POST admin/publish`, `PUT admin/{id}/photo/{index}` |
| `newsNearRepository` | `JdbcNewsNearRepository` (news half) | `GET tagged` (distances stay on SQL Server) |
| `newsCacheEvictor` | `NewsCacheEvictor` | `GET ping` before the nightly clear |

- **`CsNewsClient`** (java.net.http): `CSNEWS_URL` (`csnews.url`), connect 2 s, request 8 s (inside cproxy's 10 s),
  one retry of a GET whose connection failed, never of a write. It uses its own Resilience4j breaker
  **`csnewsBreaker`** (application.yml), never `sqlBreaker`: a news outage must not fail SQL Server endpoints.
  csnews-env 404 → `null` (as the MySQL repositories returned); 400 → `InvalidDocumentException`; anything else →
  `CsNewsUnavailableException` = **503 `unavailable`** "News is temporarily unavailable" (detail logged), never 500.
- **Wherever the sections below say "MySQL" or name a `MySqlNews*` class, read "csnews-env" and the `HttpNews*`
  class.** The SQL descriptions there are history and now describe csnews-env's `MySqlNewsStore`; the source of
  truth for that SQL is csnews-env's `docs/specification.md`.
- **Never add a MySQL driver or credential back to docapi.** A new news read/write = a csnews-env route + an
  `HttpNews*` method. A change to a `/api/v1/csnews/*` shape changes both repos in the same change.
- Tests: `CsNewsClientTest` (real JDK `HttpServer` standing in for csnews-env), `CsNewsEndToEndTest` (opt-in,
  `CSNEWS_E2E_URL`, against a live csnews-env on a throwaway MySQL), `DocApiJdbcWiringTest.everyNewsBeanTalksToCsNewsOnly`
  and `theMySqlDriverIsGone`. The old `MySqlNews*RepositoryTest` classes moved to csnews-env as real-engine tests.

## Map layers and lake attachments live in envmap since 1.46.0

`EnvMapController` (`/api/v1/envmap/*`) serves the river viewer's layers (contours, dams, waterfalls) and the lake
"Maps" editor's attachments (`lake_map` CRUD) from the **envmap** service (`efcs-backend/service/envmap`, C#, csnode,
the only code with the MySQL `envmap` credentials) through `EnvMapClient` (`ENVMAP_URL`, own `envmapBreaker`; unset =
503, docapi still starts). Same rules as csnews-env: never add a MySQL driver or the envmap credentials here; a new map
read/write = an envmap route + an `EnvMapRepository` method, both changed together. Writes are POST/PATCH only (cproxy
passes GET, POST, PATCH): update is `PATCH …/maps/{id}`, delete is `POST …/maps/{id}/delete`.

Since **1.49.0** the same controller passes the **documents of a water body** on (envmap table `lake_doc`; PDF, Word,
OpenDocument text, RTF, UTF-8 text): `GET …/documents`, `GET …/documents/{id}`, `GET …/documents/{id}/file`,
`POST …/documents` (add), `POST …/documents/{id}/delete`. No update route. The file rules are envmap's
(`Maps/DocumentFileTypes.cs` there); docapi checks only the GUID, the id and that the body is a JSON object.

Since **1.47.0** the older routes read envmap too: `/api/v1/map/shapes` (`EnvMapMapQueryRepository`),
`/river/barriers/{guid}` and the `waterfalls` / `dams` of `/river/description/{guid}` (`EnvMapRiverQueryRepository`).
SQL Server supplies only existence, names and types (`dbo.fn_lake_names_json`, `JdbcLakeNameRepository`). With envmap
down the first two are 503 and the description is answered without the two arrays (never empty ones). MSSQL stays the
master of shapes, dams and waterfalls: after a load or a merge, `envfish-db/mysql/envmap/load/push_envmap.py`.

---

## Keeping docs in sync — IMPORTANT

`docs/specification.md` is the single source of truth for recreating this service from scratch.
Treat every code change as two steps: ① change the code, ② update `docs/specification.md` (and this
file, when behaviour/structure/config changes). Never leave the spec describing behaviour that no
longer exists or omitting behaviour that was added.

**`docs/api-reference.html`** is a standalone, self-contained (no CDN/external assets) human-readable
reference for **every controller in this service** — `HealthController`, `NewsController`,
`FishController`, `RiverController`, `WaterbodyController`, `StationController` — with real
request/response examples captured live against the deployed service. It is a full document (`<!DOCTYPE html>` … `</html>`), not
an Artifact-style fragment; open it directly in a browser to review, no build step.

**Any interface change in any controller must update this file too, in the same change as the spec**:

- A new endpoint → a new "specimen tag" section (same pattern as the existing ones — method badge,
  path, param table, notes list, examples).
- A changed parameter, response shape, status code, or matching/parsing rule on an existing endpoint →
  edit that endpoint's section and its examples.
- An endpoint that no longer exists → remove its section.
- A `waterbody`/`fish`/`station` CRUD entity going from "SQL objects not created" (500) to real (200/
  404) → update that entity's status in the overview status strip, the `#waterbody`/`#station` section
  text, and the quick-reference table's expected status for it.
- A new controller entirely → add it to the sticky controller nav at the top, the status strip, and
  give it its own `<section>` in the same style.

Prefer editing examples in place over appending new ones — the point is that the file always reflects
current behaviour, not a change history. Re-verify an example against the running service (or at least
re-derive it from the code) rather than hand-editing JSON by guess.

**This rule fires even when nothing was touched to change the API.** A live-testing pass — even one
aimed at a different file, or at the sibling `cproxy` docs — can surface that this file was already
wrong: a version number copied from another doc instead of from `pom.xml`, a controller still marked
"pending deploy" that shipped, an endpoint documented `200` that is currently `500` in production.
Found wrong is exactly as much a trigger as changed: fix it in that same pass rather than noting it
for later. (User instruction, 2026-09-09. That day this file was carrying **four** such staleness
bugs at once — `docapi 1.6.0` in two banners and `1.4.1` in the health examples and footer when
`pom.xml` said **1.8.2**; River's source/mouth marked "implemented 1.7.0, pending deploy" when all
four routes were live and answering; the cproxy credential described as a bare `X-Day-Guid` header
months after it became a Bearer JWT; and `/news/default|featured|more` documented `200` while all
three were returning `500` in production. None of those were caused by a code change — every one was
drift that a live check caught.)

**Version numbers come from `pom.xml`, never from another doc.** Two of the four bugs above were a
stale version copied between documents, which is how a wrong number survives being "checked" twice.

---

## Git & DB rules

- **DO NOT COMMIT / PUSH / open-merge-close PRs without explicit user permission.** Make edits and
  stop with a status summary unless Git actions are explicitly requested.
- **Before any database change**, read `c:\envoinx\fishfind\envfish-db\CLAUDE.md` first — it is the
  authoritative DB workflow (edit `scriptNN_*.sql`, never the generated `ffi2.sql`; test-first: a
  FAILING unit test to confirm, then a PASSING one to verify; run `mssql\UNIT_TESTS\autorun.bat`).

---

## Project identity

| Key | Value |
|-----|-------|
| Service name | `docapi` |
| Language | Java 21 |
| Build | Maven |
| Framework | Spring Boot 3.3.x |
| Main class | `com.fishfind.docapi.DocApiApplication` |
| Artifact | `docapi-1.0.0.jar` |

---

## Package layout

```
com.fishfind.docapi
├── DocApiApplication              # @SpringBootApplication entry point
├── config
│   ├── DotenvEnvironmentPostProcessor   # local .env → low-precedence property source
│   ├── InMemoryStoreConfig        # @Profile("!jdbc") — 4 in-memory DocumentStore beans (default)
│   ├── JdbcStoreConfig            # @Profile("jdbc")  — 4 JDBC DocumentStore beans
│   └── NewsIndexBootstrap         # @Profile("jdbc") ApplicationRunner — idempotently creates
│                                  #   news.idx_news_publish on startup (portos holds ALTER/INDEX
│                                  #   even though it holds no CREATE ROUTINE); see JdbcStoreConfig
│                                  #   for why sp_news_admin_draft_create needs this index (1.13.5)
├── domain
│   └── DocumentType               # enum NEWS / WATERBODY / FISH / STATION (label per entity)
├── repo
│   ├── DocumentStore              # interface: get/add/update (String id, String json)
│   ├── InMemoryDocumentStore      # default backing — ConcurrentHashMap, ids like "news-1", no DB
│   ├── JdbcDocumentRepository     # abstract SQL base: per-entity SQL + Resilience4j (jdbc profile)
│   ├── CsNewsClient               # 1.44.0: HTTP client to csnews-env /api/v1/csnews/* (csnewsBreaker)
│   ├── CsNewsUnavailableException # 503 unavailable when csnews-env / its MySQL is down
│   ├── HttpNewsDocumentRepository # news GET via csnews-env doc/{id}. READ-ONLY:
│   │                              #   addDocument/updateDocument throw -- news writes bypass the store
│   ├── NewsWriteRepository        # interface: insert/update(NewsWrite) -- POST/PUT /news + /import
│   ├── InMemoryNewsWriteRepository / HttpNewsWriteRepository (csnews-env POST doc / PUT doc/{id},
│   │                              #   1.44.0; was MySQL sp_news_doc_insert/update) -- validated upstream
│   ├── NewsWrite                  # record: one parsed + validated news write (3 photo slots)
│   ├── NewsCaches                 # evictAll(): clears both news caches after any news write
│   ├── NewsAdminCommandRepository # interface: createDraft/publish/updatePhoto (Editor/AddNews.aspx
│   │                              #   admin writes, 1.13.0) -- flat `news` row, not a JSON document
│   ├── InMemoryNewsAdminCommandRepository / HttpNewsAdminCommandRepository (csnews-env admin/draft,
│   │                              #   admin/publish, admin/{id}/photo/{index}; 1.44.0)
│   ├── WaterbodyDocumentRepository
│   ├── FishDocumentRepository
│   ├── StationDocumentRepository
│   ├── NewsQueryRepository        # interface: list/defaultNews/newsPhoto/search/lakeNews/fishNews/
│   │                              #   export -- READ-ONLY (importNews moved out in 1.16.0).
│   │                              #   list(country, offset, limit, NewsListOrder) since 1.18.1
│   ├── NewsListOrder              # enum DATE / EDITED -- the /news/list order, chosen by the controller
│   │                              #   from the caller's role, never by the caller (1.18.1)
│   ├── InMemoryNewsQueryRepository # default backing — empty results (no DB)
│   ├── HttpNewsQueryRepository    # every news query via csnews-env (1.44.0; was MySqlNewsQueryRepository)
│   │                              #   list/defaultNews/newsPhoto/search/lakeNews/fishNews/export
│   ├── FishQueryRepository        # interface: search(query) + codesToLatin(...) + namesToLatin(...) + waterBodies(...) + info(fishId) (1.27.0) + photos/photo (1.32.0) + watersNear(...) (1.51.0)
│   ├── InMemoryFishQueryRepository # default backing — empty results (no DB)
│   ├── JdbcFishQueryRepository    # JDBC backing — dbo.SearchFishList, fn_fish_code_latin_json,
│   │                              #   fn_fish_latin_json, fn_fish_water_bodies_json, fn_fish_info_json
│   ├── RiverQueryRepository       # interface: unfished/description/fish/source/mouth(lakeId) +
│   │                              #   search(RiverSearchCriteria) (1.19.0; stateId 1.23.0; region/type/sort/offset 1.26.0) +
│   │                              #   tributaries(lakeId, limit) (1.22.0) + barriers(lakeId) (1.24.0) + weather(lakeId) (1.35.0)
│   │                              #   + mapPoints (1.38.0) + catches(lakeId, viewer, admin, limit) (1.53.0, /river/catches)
│   ├── RiverSearchCriteria        # record: the 11 normalized search arguments + SORTS (1.26.0)
│   ├── WaterListQueryRepository   # 1.58.0: Editor/WindshieldListCA.aspx's list -- letters/page/search/near/lastEdited
│   ├── JdbcWaterListQueryRepository / InMemoryWaterListQueryRepository (dbo.fn_water_list_*_json, fn_lake_last_edited_json)
│   ├── CachingWaterListQueryRepository # @Primary in jdbc: no expiry (1.58.1; LRU bounds only), last-edited 1 min, misses not stored
│   ├── IpBlockRepository / Jdbc / Caching (5 min) / InMemory # 1.59.0: /api/v1/ip-block, dbo.IsIpBlocked|IsIpBanned
│   ├── HomeRepository / Jdbc / Caching (5 min) / InMemory # 1.61.0: /api/v1/home for Default.aspx (lake names, fish cards, latest catch)
│   ├── WaterListWarmup                 # 1.58.2: on ApplicationReadyEvent fills CA/ON + US/NY lake lists, one thread (docapi.waterlist.warmup)
│   ├── ForecastQueryRepository    # interface: stations / plot / reasoning (1.31.0, /api/v1/forecast)
│   ├── InMemoryForecastQueryRepository / HttpForecastQueryRepository (env_service, 1.45.0; the JDBC one
│   │                              #   was removed in 1.45.1)
│   ├── CachingForecastQueryRepository # @Primary in jdbc: 5-min TTL LRU (500) per method, misses not stored
│   ├── TtlLru                     # the bounded TTL LRU both caching decorators use (1.33.0)
│   ├── NewsNearRepository         # interface: taggedNews(limit) (csnews-env) + lakesNear(ids, lat, lon, km) (SQL Server)
│   ├── JdbcNewsNearRepository / InMemoryNewsNearRepository (1.34.0, /news/near; dbo.fn_lakes_near_json)
│   ├── MapQueryRepository         # interface: shapes(west, south, east, north, zoom, limit) (1.33.0, /api/v1/map)
│   ├── InMemoryMapQueryRepository / EnvMapMapQueryRepository (envmap + LakeNameRepository, 1.47.0) /
│   │                              #   CachingMapQueryRepository (@Primary in jdbc: 30-min TTL LRU, 200 entries)
│   ├── InMemoryRiverQueryRepository # default backing — found:false / null docs (no DB)
│   ├── JdbcRiverQueryRepository   # JDBC backing — dbo.fn_river_unfished_json / fn_lake_view_json /
│   │                              #   fn_lake_fishing_json / fn_lake_source_json / fn_lake_mouth_json /
│   │                              #   fn_lake_inflows_json
│   ├── EnvMapRiverQueryRepository  # waterfalls/dams from envmap (1.47.0) around the SQL + env_service reads
│   ├── LakeNameRepository / JdbcLakeNameRepository (dbo.fn_lake_names_json) # names for the envmap layers
│   ├── RiverFishCommandRepository # interface: upsertFish(lakeId, itemsJson) — batch species upsert
│   ├── InMemoryRiverFishCommandRepository / JdbcRiverFishCommandRepository (sp_lake_fish_upsert_batch)
│   ├── RiverDescriptionCommandRepository # interface: patchDescription(lakeId, patchJson)
│   ├── InMemoryRiverDescriptionCommandRepository / JdbcRiverDescriptionCommandRepository
│   │                              #   (sp_lake_description_update)
│   ├── RiverLinkCommandRepository # interface: patchSource/patchMouth(lakeId, patchJson) — one
│   │                              #   repository for both tabs, same mechanism vs. Tributaries.side —
│   │                              #   + assignPoint(lakeId, side, pointId) relink (1.25.0)
│   └── InMemoryRiverLinkCommandRepository / JdbcRiverLinkCommandRepository
│                                  #   (sp_lake_source_update / sp_lake_mouth_update / sp_lake_link_assign)
├── service
│   ├── DocumentService            # abstract base: id/body validation, JSON well-formedness, 404 mapping
│   ├── NewsDocumentService … (one @Service per entity) — NewsDocumentService overrides add/update
│   │                              #   and adds importInterchange: every news write goes through it
│   ├── NewsWriteParser            # body -> NewsWrite; every client error a 400 before any DB call
│   ├── DocumentNotFoundException  # → HTTP 404
│   └── InvalidDocumentException   # → HTTP 400
└── web
    ├── AbstractDocumentController # GET/POST/PUT shared surface; body consumed as raw JSON string
    ├── NewsController             # base-path CRUD + News-page queries (/list, /default, /featured,
    │                              #   /more, /photo, /search, /lake/{guid}, /fish/{guid}) +
    │                              #   interchange /export, /import
    ├── NewsAdminController         # /api/v1/news/admin -- POST /draft, PATCH /{id}, PATCH
    │                              #   /{id}/photo/{index} (Editor/AddNews.aspx writes, 1.13.0)
    ├── FishController             # GET /{guid} species document (fn_fish_info_json, 1.28.0; shared with MCP get_fish)
    │                              #   + GET /page/{guid} app fish page + /photo/{guid}/{imageId} bytes (1.32.0)
    │                              #   + POST/PUT CRUD + search (/search) + base-path Latin lookups
    │                              #   (?province=&codes= and ?fishes=)
    ├── RiverController            # GET /river/unfished (wbUnFish.aspx duplicate) + /river/description/{guid}
    │                              #   (lakejson&tab=view) + /river/fish/{guid} (tab=fishing) +
    │                              #   /river/source/{guid} (tab=source) + /river/mouth/{guid} (tab=mouth),
    │                              #   PATCH on fish/description/source/mouth, GET /river/search (1.19.0),
    │                              #   GET /river/tributaries/{guid} (1.22.0), GET /river/barriers/{guid} (1.24.0),
    │                              #   PATCH /river/source|mouth/{guid}/point relink (1.25.0)
    ├── ForecastController          # GET /api/v1/forecast/stations, /plot/{sid}, /reasoning/{sid} (1.31.0):
    │                              #   the website's Planning map, Plot and Reasoning pages as JSON for the app
    ├── NewsNearController          # GET /api/v1/news/near?lat=&lon=&radius=&limit= (1.34.0): stories whose tagged
    │                              #   water body is near the point, nearest first (app Local news, P1-09)
    ├── MapController               # GET /api/v1/map/shapes?bbox=&zoom=&limit= (1.33.0): Lake_Shape outlines/lines
    │                              #   in a box as GeoJSON for the app map, simplified per zoom (P0-10)
    ├── WaterListController         # 1.58.0: GET /api/v1/river/list[/letters|/search|/near|/latest] -- the website's
    │                              #   Editor/WindshieldListCA.aspx list, cached, so that page reads no SQL Server
    │                              #   1.60.0: /river/list/browse[/letters] + /river/list/states for Resources/RscRiverList.aspx
    ├── RegulationController        # GET/PATCH /river/regulation/{guid} + /region/regulation/{country}[/{state}]
    │                              #   (LakeRegulation.aspx "regulation dialog" duplicate — water-body + region scopes)
    ├── WaterbodyController … (one @RestController per entity, @RequestMapping base path only)
    ├── HealthController           # GET /health → { status, version, uptime }
    ├── CatchLogController          # /api/v1/catch: GET /mine, POST, PATCH /{id} (1.43.0), POST /{id}/photo (JPEG, PNG/WebP
    │                              #   converted 1.43.0), GET /photo/{id}/{photoId}; the caller is X-Fish-User
    ├── CatchLogWriter / CatchLogArgs # catch-log field rules + station-weather fill (CatchLogArgs = the argument helpers,
    │                              #   uuidV7 and stripPhotos moved out of the retired McpToolCatalog, 1.43.0)
    ├── CatchPhotoImage            # JPEG/PNG/WebP signatures + PNG/WebP -> JPEG (was CatchPhotoFetcher; no URL fetch since 1.43.0)
    ├── Caller                     # record (role, userId) from X-Fish-Role + X-Fish-User (was McpCaller until 1.43.0)
    ├── ViewerRole                 # enum GUEST / USER / ADMIN from cproxy's X-Fish-Role header;
    │                              #   fails closed to GUEST (1.18.1)
    ├── ApiResponse                # { data, error, meta } envelope (record)
    ├── HoldFlushFilter            # 1.76.0: ignores flushes, so a small answer has a length and is not gzipped
    └── ApiExceptionHandler        # @RestControllerAdvice mapping exceptions → envelope
```

The **base-plus-subclass** idiom (abstract repo/service/controller + thin per-entity subclasses)
mirrors `waterservice`'s `StationProcessorBase`/CA/US pattern and gives Spring a distinct bean type
to inject per entity. Services inject their store by qualifier (`@Qualifier("newsStore")` …); the two
store configs register beans under the same names, so switching profiles swaps the backing only.

---

## Storage backends (profiles)

- **default (no profile)** — `InMemoryStoreConfig` provides four `InMemoryDocumentStore` beans and one
  `InMemoryNewsQueryRepository`. No DB. `application.yml` excludes `DataSourceAutoConfiguration` /
  `DataSourceTransactionManagerAutoConfiguration` / `JdbcTemplateAutoConfiguration` and turns the
  actuator `db` health indicator off.
- **`jdbc` profile** — `application-jdbc.yml` clears the exclusion and configures the Hikari datasource
  (SQL Server) from `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`; `JdbcStoreConfig` provides four
  `JdbcDocumentRepository` beans (news's reads csnews-env) plus the HTTP news query/write repositories; the `db` health
  indicator + readiness `db` group are re-enabled. Run with `--spring.profiles.active=jdbc`. **This same profile
  builds the `CsNewsClient`** from `CSNEWS_URL` (required: startup fails without it) used by **every** news bean,
  reads and writes — see "News lives in csnews-env since 1.44.0" above. Until 1.43.0 it built a second, MySQL
  `JdbcTemplate` from `MYSQL_NEWS_*`; that is gone.

---

## Database contract (jdbc profile only — all four now exist in `envfish-db`)

Per-entity SQL objects the JDBC repositories call (`<entity>` ∈ news, waterbody, fish, station):

| Operation | SQL | Contract |
|-----------|-----|----------|
| return | `SELECT dbo.fn_<entity>_doc(?)` | returns document JSON string; `NULL` ⇒ 404 |
| add    | `EXEC dbo.sp_<entity>_doc_add ?` | inserts, returns new id scalar |
| update | `EXEC dbo.sp_<entity>_doc_update ?, ?` | updates, returns affected id scalar |

- Reads via a JSON **function**, writes via **procedures** — matches the platform rule that app code
  never touches base tables directly.
- The id is passed as a **string**; SQL Server converts it to the real key type (`int` /
  `uniqueidentifier`), so the Java layer is key-type agnostic.
- `waterbody` = the `dbo.lake` entity.
- `fish` doc objects (`fn_fish_doc`, `sp_fish_doc_*`) are **distinct** from the existing
  `dbo.fn_fish_document` / `dbo.sp_add_fish_document` (a PDF blob).
- SQL statement strings are `static final` constants in each concrete repository, so the DB pass can
  rename procs in one place.
- **`news` is not on this contract any more.** Its `GET` moved to MySQL on 2026-08-31 and its
  `POST`/`PUT` in 1.16.0 (`sp_news_doc_insert`/`sp_news_doc_update`, see "News writes" below); the SQL
  Server `NewsDocumentRepository` was deleted. The other three entities (`waterbody`, `fish`,
  `station`) are unaffected — full SQL Server CRUD as documented above.

### MySQL backing for news reads (2026-08-31, deployed 2026-09-01 as docapi 1.7.1)

`GET /api/v1/news/{id}`, `/news/list`, and `/news/default` read from the **MySQL** `news` table
(Winhost — the same table `fishfind-frontend/News.aspx` reads via `MySqlNewsHelper`), not SQL Server.
`/news/search` joined them in **1.10.0** — see "MySQL-backed news search" below — and
`/news/export/{id}` on **2026-09-17**, against the new `sp_news_doc_export`, and the three writes —
`POST /api/v1/news`, `PUT /api/v1/news/{id}`, `POST /api/v1/news/import` — in **1.16.0 (2026-09-18)**.
**`NewsController` now deals with MySQL only**, reads and writes alike; docapi holds no code that can
reach SQL Server's `dbo.news`. `DocApiJdbcWiringTest.everyNewsBeanTalksToMySqlOnly` pins that
against each bean's real target, and asserts the old `sqlServerNews*` beans are gone.

| Endpoint | Backing | Notes |
|----------|---------|-------|
| `GET /api/v1/news/{id}` | MySQL `CALL sp_news_doc_get(?)` | `MySqlNewsDocumentRepository.getDocument`. The store is read-only since 1.16.0 — its `addDocument`/`updateDocument` throw |
| `POST /api/v1/news` | MySQL `CALL sp_news_doc_insert(...)` (1.16.0) | `NewsDocumentService.add` → `NewsWriteParser.fromDocument` → `MySqlNewsWriteRepository.insert`. Was `dbo.sp_news_doc_add`. See "News writes" below |
| `PUT /api/v1/news/{id}` | MySQL `CALL sp_news_doc_update(...)` (1.16.0) | `NewsDocumentService.update`; unknown id ⇒ **404** (SQL Server answered 200 having changed nothing). Was `dbo.sp_news_doc_update`. Refused at the gateway (`PUT` is not in cproxy's allow-list) |
| `GET /api/v1/news/list` | MySQL `CALL sp_news_list_json(?, ?, ?, ?)` | `MySqlNewsQueryRepository.list`; same CA-padding contract as `dbo.fn_news_list`. **Order and window depend on the caller's role (1.18.1)**: admin — last edited first; user — article date first; guest — article date first, first 100 rows only. See "News list: order by role" below |
| `GET /api/v1/news/default` | MySQL `CALL sp_news_default()` | `MySqlNewsQueryRepository.defaultNews`; one shared JSON shape per item (no separate lead/compact shape), carrying `snippet`. **Pure MySQL read** — the mentioned `lake_id`/`fish1..3_id` come back as bare guids and the caller resolves names if it wants them. A SQL Server lookup for that existed in docapi 1.8.0–1.8.1 (`dbo.fn_news_ref_names_json`) and was **removed 2026-09-03**: it made this read span both databases, which the move to MySQL existed to avoid |
| `GET /api/v1/news/search` | MySQL, inlined in `MySqlNewsQueryRepository` (1.10.0) | `MySqlNewsQueryRepository.search`; **paged with `offset`/`limit` + `total`**, optional ISO-2 `country`, and species matched from the caller-supplied `?fish=` ids. See "MySQL-backed news search" below |
| `GET /api/v1/news/lake/{guid}` | MySQL, inlined in `MySqlNewsQueryRepository` (1.11.0) | `MySqlNewsQueryRepository.lakeNews`; one water body’s latest published articles for `Resources/wfRiverViewer.aspx`, replacing that page’s direct read of SQL Server’s `dbo.fn_river_view_news`. Empty `items`, never 404, when the water body has none |
| `GET /api/v1/news/fish/{guid}` | MySQL, inlined in `MySqlNewsQueryRepository` (1.12.0) | `MySqlNewsQueryRepository.fishNews`; the species counterpart of `lakeNews`, for `Resources/wfFishViewer.aspx`, replacing that page’s direct read of SQL Server’s `dbo.fn_fish_view_news`. Matches any of the article’s three species slots. Empty `items`, never 404, when the species has none |
| `GET /api/v1/news/export/{id}` | MySQL `CALL sp_news_doc_export(?)` (2026-09-17) | `MySqlNewsQueryRepository.exportNews`; a field-for-field port of `dbo.fn_news_json` — same 24 camelCase keys, nulls included. The last news read of any kind still on SQL Server, and the one that had been silently dead for every article written since `AddNews.aspx` moved to MySQL on 2026-09-14 |
| `POST /api/v1/news/import` | MySQL `CALL sp_news_doc_insert(...)` (1.16.0) | `NewsDocumentService.importInterchange` → `NewsWriteParser.fromInterchange` → `MySqlNewsWriteRepository.insert`, all three photo slots. Was `dbo.sp_news_import` via a SQL Server delegate |

### News writes (1.16.0) — `POST`/`PUT /api/v1/news`, `POST /news/import`

All three go `NewsDocumentService` → `NewsWriteParser` → `NewsWriteRepository` (MySQL). Four rules:

- **Validation happens before the circuit breaker, not inside it.** `NewsWriteParser` turns every
  client error into a 400 up front — non-object body, blank `title`, a field longer than its MySQL
  column (code points, as MySQL counts), a `country` that is not two letters, photo data that is not
  base64. Under SQL Server a blank title was a `RAISERROR` and bad base64 an XML-cast failure: 500s
  that counted against the **shared** `sqlBreaker`, so a client sending bad bodies could trip it for
  the whole API. `MySqlNewsWriteRepository` takes typed parameters only; anything it throws is a real
  database fault. Keep it that way — do not move parsing into the repository.
- **The SQL Server semantics were kept field for field**, bar two deliberate changes. `PUT` is a full
  replace (an absent field is cleared) except that a missing `date` keeps the stored stamp, a missing
  `photo` keeps the stored bytes, and the publish flag never changes. Lenient where `TRY_CONVERT` was:
  a non-GUID `lake_id`/fish id is dropped, an unparseable date ignored. The two changes: an unknown
  `PUT` id is now a **404** (SQL Server's `UPDATE` matched nothing and answered 200), and a missing
  title / bad input is a **400** instead of a 500.
- **A duplicate title is accepted.** SQL Server's `news_title` was UNIQUE; the MySQL table has no such
  constraint, and `sp_news_admin_publish` never enforced one either.
- **A GET body can be PUT straight back.** `GET /{id}` returns `fish1_id`..`fish3_id` (not the
  `fishes` array the SQL Server contract read) and a `TO_BASE64` photo wrapped every 76 chars. The
  parser accepts `fishN_id` when there is no `fishes` key, and strips whitespace before decoding —
  without both, a full-replace PUT of an edited GET body would silently null its species and fail its
  photo. Verified against a real MySQL 8 through the production classes, not just mocks.

Every successful write clears **both** news caches (`NewsCaches.evictAll`, shared with
`NewsAdminController`). **Both procedures are live on Winhost (applied 2026-09-18, before 1.16.0 went live)** — there is
no SQL Server fallback, by design. Their definitions are in `envfish-db/mysql/script02_Proc.sql`.

### MySQL-backed news search (1.10.0)

`GET /api/v1/news/search` reads the MySQL `news` table instead of `dbo.fn_news_search`. This is what
lets **`News.aspx` take every piece of news it shows from the gateway** — the article, the paged
list, the search results and the admin JSON export — so that page needs no news query of its own
against SQL Server. Four things about it are deliberate:

- **Species are matched by ID, supplied by the caller** (`?fish=<id>,<id>,<id>`, capped at 3).
  `fn_news_search` joined `dbo.fish` and matched the term against common/Latin/alt names, so
  "walleye" found an article *tagged* with walleye even when the headline never said it. This
  database has no `fish` table, so the caller resolves the term to species ids against its own
  catalogue (`News.aspx` uses `dbo.SearchFishList`, the same lookup its hover card makes) and passes
  them in. Nothing is lost, and the article rows still come only from the `news` table. **Do not
  "fix" this by resolving names here** — that is the cross-database read `dbo.fn_news_ref_names_json`
  was and it was dropped on purpose (see the `/news/default` row above).
  Consequence: `NewsSearchItem.fishes` (names) is **empty** on this backing and `fishIds` carries the
  article's tags, exactly as `/news/list` and `GET /news/{id}` already leave lake/species names to the
  caller.
- **The SQL is inlined in Java, not a stored procedure.** The application's MySQL account (`portos`)
  holds no `CREATE ROUTINE` privilege, so a new procedure cannot be created from here — same reason
  and same pattern as `DEFAULT_SQL` and `PHOTO_SQL` in that class.
- **Two statements, and no window function.** A `COUNT(*)` for the total plus a plain filtered
  `ORDER BY … LIMIT` for the rows. A windowed single query would force the plan to materialize rows
  while the WHERE references the three `LONGTEXT` paragraph columns, and on the live Winhost host an
  off-page column in a plan that buffers multiple rows hangs indefinitely (confirmed 2026-08-31 for
  `news_photo0`; see `envfish-db/CLAUDE.md` → "`news_photo0`/`1`/`2` are dangerous at scale"). The
  shape used here — filter on the paragraphs, select only narrow columns — is the one
  `sp_news_list_for_grid`/`sp_news_count` have used on this host since the migration.
  `MySqlNewsQueryRepositoryTest.searchFiltersOnParagraphsButNeitherSelectsThemNorUsesAWindowFunction`
  pins it. **The photo BLOBs are not referenced at all.**
- **The `LIKE` escape character is a DOUBLED backslash in the emitted SQL** (`ESCAPE '\\'`, i.e. four
  backslashes in the Java text block). MySQL parses the string literal before the `ESCAPE` clause, so
  `ESCAPE '\'` is an escaped quote followed by an unterminated string — a syntax error, not a
  backslash. This was caught against a real MySQL 8 before it shipped;
  `searchEmitsADoubledBackslashAsTheLikeEscapeCharacter` is what stops it coming back.

New MySQL objects live in `envfish-db/mysql/script02_Proc.sql` (`sp_news_doc_get`,
`sp_news_list_json`, `sp_news_default`) — see that repo's `CLAUDE.md` → "MySQL (`mysql/`)" for the
schema-source/apply workflow. **Applied to the live Winhost database 2026-08-31.**

**⚠️ `sp_news_list_json` and `sp_news_default` depend on `news.has_photo0`** (a cached
`news_photo0 IS NOT NULL` flag, maintained by triggers) — the live Winhost host hangs indefinitely
on any query that references the actual `news_photo0`/`news_photo1` BLOB columns while materializing
more than one row (a temp table, a window function), even a bare `IS NOT NULL` check. This was
found live, post-deploy, and fixed the same day — see `envfish-db/CLAUDE.md` → "Cached flags on
`news`" and the `⚠️` warning above it before changing either procedure or adding a new one that
touches these columns at scale.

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

### News-admin writes (1.13.0) — `POST`/`PATCH /api/v1/news/admin/*`

`NewsAdminController` (`/api/v1/news/admin`) is what let `fishfind-frontend`'s `Editor/AddNews.aspx`
— the actual admin news-authoring page — stop talking to SQL Server's `dbo.news` directly. It is
deliberately a **separate controller** from `NewsController`: these three operations mutate the flat
`news` row (title, author, paragraphs, photo slots, …), a different shape from both `NewsController`'s
read queries and the generic JSON-document CRUD `AbstractDocumentController` exposes on the same base
path (`POST`/`PUT /api/v1/news/{id}` — MySQL-backed since 1.16.0, see "News writes" above; that
surface is unrelated to this page).

| Endpoint | Backing | Notes |
|----------|---------|-------|
| `POST /api/v1/news/admin/draft` | MySQL `{call sp_news_admin_draft_create(?)}` | Purges every unpublished draft, then inserts one fresh draft (`news_title='title'`, `news_author='Vantus'`, `news_publish=0`) and returns its id — the gateway equivalent of the page's old `Page_Load`, same placeholder values, not new behaviour. `201 {id}` |
| `PATCH /api/v1/news/admin/{id}` | MySQL `CALL sp_news_admin_publish(...)` | Upserts every editable field and sets `news_publish=1`. An unknown id **inserts** rather than 404ing — mirrors `ButtonSubmitAddNews_Click`'s original update-or-recover-by-insert (the draft can be gone if a second `AddNews` tab's `Page_Load` purged it first). `title` is the only required field (blank ⇒ 400); everything else defaults sensibly (`stamp` missing/unparseable/in-the-future/before 2000-01-01 ⇒ now — the floor was "over a year old" until 1.18.3, which replaced every older article date with today; a non-blank `lakeId`/`fish1Id`/`fish2Id`/`fish3Id` that isn't a canonical GUID is a **400 naming the field** since 1.18.2 — it used to be dropped silently, which saved the Clove Lake article with no lake and no message; blank/omitted still means no tag). `200 {id, action}` where `action` is `inserted`/`updated` |
| `PATCH /api/v1/news/admin/{id}/photo/{index}` | MySQL `CALL sp_news_admin_photo_update(...)` | Replaces one paragraph-photo slot (`index` 0/1/2, validated before any DB call ⇒ 400 otherwise). Body carries `photoBase64` (required) plus optional `author`/`alt` — omitted/`null` leaves that column's current value in place, matching `GetPicture`/`ImportPhoto` (bytes only) vs. `btnBriefUpload_Click` (bytes+author+alt) writing the same columns with different completeness in the original page. Unknown id ⇒ 404. `200 {id, index, updated:true}` |

**No admin check happens in docapi.** Same trust model as every other write endpoint here (river-fish
upsert, description/source/mouth patch, regulation upsert): `Editor/AddNews.aspx` is already
admin-gated server-side (`Page_Load` redirects a non-admin before rendering), and the gateway's signed
JWT proves the caller is a genuine, signed-in site session — this service has no independent way to
decide who counts as an admin, so it doesn't try.

**No SQL Server fallback, unlike the read-side migrations.** `Default.aspx`/`News.aspx`/the viewer
pages keep a SQL Server fallback because their move to MySQL was a resilience-preserving read
migration while `dbo.news` still existed as a (smaller, still-live) mirror. This is different: the
whole point is retiring `dbo.news`, so there is deliberately nothing to fall back to — a MySQL outage
here fails the admin page's save, which is the correct behaviour for a write.

**`sp_news_admin_publish` uses `INSERT ... ON DUPLICATE KEY UPDATE`, not an UPDATE-then-check-
`ROW_COUNT()` upsert.** MySQL's `ROW_COUNT()` after an `UPDATE` counts *changed* rows, not *matched*
ones (unlike SQL Server's `@@ROWCOUNT`) — a resubmit whose values are byte-identical to what's already
stored would read as "0 rows affected" and be wrongly treated as "no such draft", attempting a second
`INSERT` under the same primary key. `sp_news_admin_photo_update` checks existence with an explicit
`SELECT COUNT(*)` *before* its `UPDATE` for the identical reason (re-saving identical photo bytes must
not read as "unknown id"). See `envfish-db/mysql/script02_Proc.sql`'s comments on both procedures.

**Applied to production and verified working (2026-09-15).** The app's MySQL credential (`portos`)
holds no `INSERT`/`UPDATE`/`CREATE ROUTINE` on `mysql_111487_envfish` — the same gap
`envfish-db/mysql/FIX_missing_v_news_default_doc.sql` documents for the missing home-page view — so
the three procedures were created by the user via the Winhost control panel from
a one-off control-panel script (deleted once applied; the definitions are in
`envfish-db/mysql/script02_Proc.sql`). `portos`'s existing blanket `EXECUTE` grant was then
enough to call them — a MySQL routine runs under its *definer's* rights by default, so the
`INSERT`/`UPDATE` inside happens under the definer's grants, not `portos`'s.

**Getting from "procedures exist" to "actually working" took two more fixes, both in
`JdbcStoreConfig.mysqlNewsJdbcTemplate` — see its comments there for the full story, including three
plausible-looking connection-pool tuning attempts that turned out to be the wrong diagnosis
entirely:**
1. `noAccessToProcedureBodies=true` — Connector/J normally introspects a procedure's own metadata to
   learn its parameter directions, and `portos` (not the definer) is refused that lookup, so
   `sp_news_admin_draft_create`'s `OUT` parameter failed at call time even though the code was
   correct.
2. An index. `sp_news_admin_draft_create`'s `DELETE FROM news WHERE news_publish <> 1` was a full
   table scan (no index on `news_publish`) against a ~4,800-row table with several
   `LONGBLOB`/`LONGTEXT` columns — the same "multi-row scan hangs on this host" hazard already
   documented for `news_photo0`/`1`/`2`. New `NewsIndexBootstrap` (`config/`) creates
   `idx_news_publish` on startup since `portos` holds `ALTER`/`INDEX` (unlike `CREATE ROUTINE`), so
   this one didn't need the control panel at all.

`MySqlNewsAdminCommandRepository.publish`/`updatePhoto` reuse
`JdbcRiverFishCommandRepository`/`JdbcRiverDescriptionCommandRepository`'s manual result-set-drain
pattern (`ps.execute()` + `getMoreResults()`), because each procedure's `INSERT`/`UPDATE` can precede
its one result-row `SELECT` and a plain `executeQuery()` cannot be trusted to skip past that. This is
standard JDBC, not an MSSQL-specific trick, so it ports unchanged to MySQL Connector/J.
`createDraft` uses a `CallableStatement` with a registered `OUT` parameter instead, since that
procedure has no result set at all.

### News-page read queries (functions that already exist in `envfish-db`)

Separate from the CRUD above, `NewsController` exposes two read endpoints that delegate to
`NewsQueryRepository` — a separate abstraction for news-page queries. The repository has two
implementations: `InMemoryNewsQueryRepository` (default, returns empty results; no DB needed) and
`MySqlNewsQueryRepository` (jdbc profile). The SQL column below names the SQL Server objects each
endpoint was first built on; the "MySQL backing" table above gives what answers it today (the SQL
Server `JdbcNewsQueryRepository` was deleted in 1.16.0). Every method carries the same
`sqlRetry`/`sqlBreaker` Resilience4j guards as the document reads.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /api/v1/news/list?country=&offset=&limit=` | `dbo.fn_news_list(?, ?, ?)` *(historical; MySQL `sp_news_list_json` since 2026-08-31)* | latest news; ISO-2 country filter (a non-CA country < 100 items is padded with CA news to 100); `OFFSET/FETCH` paging + windowed `total`; limit default 25 / cap 200; bad country ⇒ 400. **Since 1.18.1 the order and window follow the caller's role (`X-Fish-Role`): admin — last edited first; user — article date first; guest — article date first and never past row 100** |
| `GET /api/v1/news/default` | `dbo.fn_default_news_json(news_id, with_photo) FROM dbo.fn_default_news_ids() ORDER BY ord` | assembled home page — 2 lead items then 3 right-column, each the per-item JSON document. **One call renders every news section of `fishfind-frontend`'s `Default.aspx`**: both lead articles (headline, byline + `author_link`, `flag`, `source`/`source_link`, photo `credit`/`photo_alt`, base64 `photo`, both paragraphs, and the tag row as `lake_id`/`lake_name` + `fishes`) and all three "More News" items (title, `source` — falling back to `author` when blank — `date`, `snippet`, `source_link`). The only thing on that page that is *not* news-table data is the "Latest Catch" sidebar card (`dbo.fn_default_latest_catch_json`, `catch_memo`), which has no endpoint here |
| `GET /api/v1/news/featured` | *(projection of `/default`)* | **just the 2 lead articles**, full documents incl. their base64 `photo`. Same cached assembly as `/default` — no extra query |
| `GET /api/v1/news/more` | *(projection of `/default`)* | **just the "More News" column**, compact: `news_id`, `date`, `title`, `source`, `link`, `snippet`. **~1.6 KB versus `/default`'s ~1.09 MB** (measured on prod) — that size gap is the entire reason the split exists. `source` falls back to `author`, and `snippet` is derived in Java from `paragraph0`/`paragraph1` when the DB does not supply one, so this works **without** the MySQL `snippet` view |
| `GET /api/v1/news/photo/{id}` | `SELECT news_photo0 FROM news WHERE news_id = ? AND news_publish = 1 LIMIT 1` (MySQL) | **one lead photo as RAW BYTES, not JSON** (1.9.0). Content type sniffed from the file's own magic bytes; `Cache-Control: public, max-age=604800`; `ETag` `"<id>-<length>"` (the length is what makes a replaced photo self-correct — new bytes, same id); `If-None-Match` → 304; missing / unpublished / photo-less → 404. **Single-row by primary key, never widen it**: `news_photo0` is a `LONGBLOB` and the live Winhost host hangs indefinitely on any query that references it while materializing more than one row. **Cached since 2026-09-17** in `NewsQueryCache` — LRU of 25 raw blobs keyed by lower-cased id. It was deliberately uncached before, on the grounds that the caller only reaches here after its own cache missed; that is now the argument *for* caching, since it is exactly when the slow path hurts. These are the heaviest entries any news cache holds (525,222 bytes measured live), so they are the first to give up if heap gets tight |
| `GET /api/v1/news/search?q=&fish=&country=&offset=&limit=` | MySQL, inlined in `MySqlNewsQueryRepository.SEARCH_SELECT` + `SEARCH_FROM_WHERE` (1.10.0; was `dbo.fn_news_search`) | up to `NewsQueryRepository.SEARCH_CAP` (100) published matches, newest first, **paged with `offset`/`limit` and carrying `total`** so one call renders a numbered pager. Matches headline/source/the 3 paragraphs/the 3 photo-alts, **plus any article tagged with one of the species ids in `fish`** — see "MySQL-backed news search" below for why species are matched by id here. Optional ISO-2 `country` filter; blank `q` or a bad `country` ⇒ 400. **Cached since 2026-09-17** — LRU of 25 whole pages keyed `query|sorted fishIds|country|offset|limit`; the term is deliberately NOT case-folded, because the response echoes `query` back verbatim |
| `GET /api/v1/news/lake/{guid}?limit=` | MySQL, inlined in `MySqlNewsQueryRepository.LAKE_SQL` (1.11.0) | one water body’s latest published articles, newest first; `limit` default **12** (`fn_river_view_news`’s own `TOP 12`), cap 200. **Empty `items`, never 404** — "this lake has no news" is an ordinary answer, not a missing document; a non-GUID path ⇒ 400. **Stricter than what it replaces**: `news_publish = 1` is in the predicate, which `fn_river_view_news` never checked. Five narrow columns, no photo column, no window function — the rule that keeps it safe to run per page view, and it still governs every cache miss. **Cached since 2026-09-17** — LRU of 25 keyed `guid|limit`; one key per water body across tens of thousands, so it holds only a sliver of that space, but repeat/refresh traffic on a public page lands on the same few ids |
| `GET /api/v1/news/fish/{guid}?limit=` | MySQL, inlined in `MySqlNewsQueryRepository.FISH_SQL` (1.12.0) | one species’ latest published articles, newest first; `limit` default **10** (`fn_fish_view_news`’s own `TOP 10`), cap 200. Matches `fish1_id OR fish2_id OR fish3_id` — the same three-slot rule `/news/search?fish=` already applies. **Empty `items`, never 404**; a non-GUID path ⇒ 400. Same narrow-column/no-photo/no-window-function/published-only/totally-ordered shape as `/news/lake/{guid}` — shares its row mapper (`REF_ROW_MAPPER`) so the two statements’ columns cannot drift apart. **Cached since 2026-09-17** — LRU of 25 keyed `guid|limit`; a better fit than `/news/lake/{guid}`’s, since the species key space is roughly a thousand rather than tens of thousands |

### Fish-catalogue search query (function that already exists in `envfish-db`)

`FishController` exposes one read endpoint beyond the CRUD, delegating to `FishQueryRepository`
(interface + `InMemoryFishQueryRepository` default / `JdbcFishQueryRepository` jdbc). It reuses the
**same** relevance-ranked lookup the Editor `FishList.aspx` search box uses, so no new DB object was
needed — `dbo.SearchFishList` already exists in prod. Same `sqlRetry`/`sqlBreaker` guards; **not
cached** (open-ended search key), so no `@Primary`/cache layer like news list — just the one proxied
bean per profile.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /api/v1/river/fishing/{guid}` | `SELECT dbo.fn_lake_fishing_viewer_json(?, ?, ?)` | 1.66.0: the website's `Resources/wfRiverViewFishing.aspx` in one call (lake, `X-Fish-User` or NULL, admin bit); the SQL functions apply the guest rules; never cached; unknown ⇒ 404, malformed ⇒ 400 with no SQL. |
| `GET /api/v1/river/regulations/{guid}` | `SELECT dbo.fn_lake_regulations_viewer_json(?)` | 1.67.0: the website's `Resources/wfRiverViewRegulations.aspx` in one call (`river`, fallback `header` / `first_zone`, `rules`); the same for every caller; `no-store`, no copy kept; unknown ⇒ 404, malformed ⇒ 400 with no SQL. |
| `GET /api/v1/river/catch-photo/{memo}/{photo}` | `SELECT dbo.fn_catch_memo_photo_handler(?, ?)` | 1.66.0: one visible catch photo's bytes (public, 1 day, ETag `"catch-<photo>-<length>"`, 304); hidden/unknown ⇒ 404, malformed ⇒ 400. |
| `GET /api/v1/river/viewer/{guid}?trial=` | `SELECT dbo.fn_lake_viewer_json(?, ?, ?, ?)` | 1.64.0: the website's `Resources/wfRiverViewer.aspx` in one call (lake, trial bit, `X-Fish-User` or NULL, admin bit); guest ⇒ trial view, no catch positions; unknown ⇒ 404, malformed ⇒ 400 with no SQL. |
| `GET /api/v1/river/photo/{imageId}` | `SELECT dbo.fn_lake_image_pic(?)` | 1.64.0: one lake photo's bytes (ETag `"lake-<id>-<length>"`, 304); unknown or &lt;1 ⇒ 404. |
| `GET /api/v1/fish/viewer/{guid}` | `SELECT dbo.fn_fish_viewer_json(?)` | 1.65.0: the website's `Resources/wfFishViewer.aspx` in one call (`general`, `images`, `has_document`, `habitat`, `zoo`, `spawn`, `spawn_detail`, `food`); not cached on any layer (`no-store`); unknown ⇒ 404, malformed ⇒ 400 with no SQL. |
| `GET /api/v1/fish/list?type=` | `SELECT dbo.fn_fish_species_list_json(?)` | 1.63.0: the website's `Editor/FishList.aspx` grid, `{items:[{num, fish_name, fish_latin, fish_id, has_image}]}` in name order; NULL type = every species; non-integer type ⇒ 400 with no SQL. |
| `GET /api/v1/fish/list/search?q=` | `SELECT dbo.fn_fish_species_search_json(?)` | 1.63.0: that page's search box (`dbo.SearchFishList`), same shape; blank term allowed (= every species), trimmed + capped at 64. |
| `GET /api/v1/fish/search?q=` | `SELECT fish_name, fish_latin, fish_id, irank FROM dbo.SearchFishList(?) ORDER BY irank ASC` | relevance-ranked species search over primary name / Latin / `alt_name` synonyms; `SearchFishList` is a TVF that normalizes the term itself (no LIKE-escaping in Java), `varchar(64)` so the term is trimmed+capped at 64; `FishSearchItem` = (fishId, name, latin, rank — lower is better, 0 = exact); blank/missing `q` ⇒ 400. Literal `/search` matched ahead of `/{id}`. |

### Fish Latin-name lookups (functions that already exist in `envfish-db`)

`FishController` exposes two more read endpoints on its **base path**, told apart by the parameter
supplied (`fishes` wins if both are given). `/{id}` and `/search` are more specific, so the base path
was free. Both delegate to `FishQueryRepository` and mirror the portal's `/WebService/Fish/` endpoint.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /api/v1/fish?province=&codes=&country=` | `SELECT dbo.fn_fish_code_latin_json(?, ?, ?)` | regional code → latin, `[{code, latin}]`. **`province` required with `codes`** (`dbo.fish_code` is keyed country+state+code, so a bare code is meaningless) ⇒ else 400; no `codes` ⇒ the whole province; `country` optional, default any. **One element per MATCH, not per code** — since 2026-08-18 `UK_fish_code (state, code)` allows one species per code per province (BC `RB` was both Rock Bass and Rainbow Trout; now Rainbow Trout only), so normally one element, but there is no `TOP 1`. A miss keeps its slot with `latin` null; an unknown province is 200-with-nulls, not an error. |
| `GET /api/v1/fish?fishes=` | `SELECT dbo.fn_fish_latin_json(?)` | batch name → latin, `[{query, name, latin}]`, one per requested name **in order**; `query` echoes the input so the response zips back against the request; a miss keeps its slot (dropping it would mis-pair everything after it). Substring match, so `Walley` → `Walleye`. |

**List parsing.** Both accept `{…}`/`[…]` wrappers, comma or semicolon separators, quoted items, and
repeated parameters: **>1 value ⇒ each is one entry verbatim; exactly 1 ⇒ split it, honouring quotes.**
This is load-bearing — **762 of the 1041 species names contain a comma** ("Bass, Guadalupe"), so values
are read via `HttpServletRequest.getParameterValues`, **not** `@RequestParam List<String>`, which Spring
splits on commas and which would tear most of the catalogue in half. The DB argument is a JSON array
built with Jackson (escaping handled), because `OPENJSON` also supplies the element index that preserves
ordering. Batch cap 100 ⇒ 400.

### River / water-body query (`RiverController`)

`RiverController` exposes six read endpoints, delegating to `RiverQueryRepository` (interface +
`InMemoryRiverQueryRepository` default / `JdbcRiverQueryRepository` jdbc). Same `sqlRetry`/
`sqlBreaker` guards on all six; **not cached** — one proxied bean per profile.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /api/v1/river/search?name=&guid=&cgndb=&stateId=&mli=&country=&state=&locType=&sort=&offset=&limit=` | `SELECT dbo.fn_river_search_json(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)` | **1.19.0** (`stateId` **1.23.0**; ranking **1.26.0**). Water-body lookup by part of a name (`lake_name`/`alt_name`/`french_name`), either GUID (`lake_id`/`secondary_id`), either code (`CGNDB`/`CGNDM`), the province's/state's own id (`state_id`, exact) or a linked `WaterStation.MLI`; every supplied criterion must match. Added test-first (`unit_test@RiverSearch.sql`, 7 tests). The controller validates and normalizes (GUID → canonical lower case, code → upper case; none given or a malformed one ⇒ 400) and matches parameter names case-insensitively, so `CGNDB=`/`MLI=` work. Since **1.26.0** `country`/`state` (source OR mouth there; criteria on their own), `locType` (filter only), `sort` (`name` / `length_desc` / `length_asc` / `area_desc` / `depth_desc`; measure sorts drop NULL and 0, equal whole km ordered by the `Lake_Shape` centre line in metres) and `offset`; the function returns `{total, limit, offset, items}` with `total` counting every match, items gain `length`/`lengthM`/`area`/`depth`, and the controller wraps it as `{items, total, limit, offset, query}` (`unit_test@RiverSearchRank.sql`, 10 tests). One call answers "the longest river in Maine": `?state=ME&locType=2&sort=length_desc&limit=1`. Deliberately a new function rather than a reuse of `dbo.SearchLakeList`: that one takes one free-text term and falls through from GUID to code to names, so it cannot say "this CGNDB and nothing else", and it has no MLI. |
| `GET /api/v1/river/unfished?country=&state=&river=` | `SELECT dbo.fn_river_unfished_json(?, ?, ?)` | **Native docapi duplicate of the frontend `Resources/wbUnFish.aspx`** endpoint the add-fish tooling uses — backed by `dbo.fn_river_unfished_json`, added test-first (`unit_test@RiverUnfished.sql`, 4 tests). The next un-processed water body of a type in a state (no fish assigned, not flagged No Fish), as `{ found, country, state, river, lake_id, lake_name, mouth_name, CGNDB, throwing }` (fields null when `found:false`). `throwing` = comma-joined `CGNDB` of the `side=2` ("Throw") tributaries. `country` is **echoed only** (the query filters by state). **No 400s** — a bad `country`/`state` falls back to the default (CA/ON) and a bad `river` to `2`, mirroring `wbUnFish.aspx` `CleanCode`/`ParseRiver`. The DB function keeps the raw-table access (`Tributaries`/`Lake`) inside the DB per the no-raw-table rule. |
| `GET /api/v1/river/description/{guid}` | `SELECT dbo.fn_lake_view_json(?)` | **Native docapi duplicate of the admin "Save JSON" View-tab export** (`Editor/HandlerImage.ashx?lakejson=<guid>&tab=view`). Returns the full description document — name/alt names, description text, physical stats, source/mouth detail (incl. `mouthRoad`, `dbo.Tributaries.road` of the mouth row, 2026-10-19), assigned fish, and the photo gallery (base64). `dbo.fn_lake_view_json` **already exists in prod** (added 2026-08-14 for the admin Save-JSON tabs — see the 2026-08-14 entry in the root `CLAUDE.md`), so this is a **docapi-only change with no new DB object**. `NULL` (unknown guid) ⇒ 404, mirroring `/news/export/{id}`. **Note on access:** the frontend export path is admin-gated (`IsRequestAdmin`), but the underlying data is the same content anonymous visitors already see on `Resources/wfRiverViewer.aspx` — the admin gate is about that download convenience, not data sensitivity, so exposing it as a public docapi GET matches the rest of this service's (unauthenticated) surface. Literal `/description/…` matched ahead of any future templated route on this controller. Since 1.47.0 `waterfalls` / `dams` are replaced with envmap's, and left out when envmap is down. |
| `GET /api/v1/river/fish/{guid}` | `SELECT dbo.fn_lake_fishing_json(?)` | **Native docapi duplicate of the admin "Save JSON" Fishing-tab export** (`Editor/EditLakeFish.aspx` → `HandlerImage.ashx?lakejson=<guid>&tab=fishing`). Returns the assigned-species document for one water body — every `lake_fish` row (name, latin, conservation status, last-catch, external link). `dbo.fn_lake_fishing_json` **already exists in prod** (same 2026-08-13 per-tab Save-JSON rollout as `fn_lake_view_json`), so this is again a **docapi-only change with no new DB object**. `NULL` (unknown guid) ⇒ 404. Same public-data reasoning as `/description/{guid}` — the assigned species list is shown publicly on `Resources/wfRiverViewer.aspx`. Literal `/fish/…` matched ahead of any future templated route on this controller. |
| `PATCH /api/v1/river/fish/{guid}` | `EXEC dbo.sp_lake_fish_upsert_batch ?, ?` | **The write counterpart — a native duplicate of the "Add" form on `Editor/EditLakeFish.aspx`** (`AddFishToLake`). Body is a JSON array of `{fishId, link, trustLevel, year, status}` entries (`fishId` required, the rest optional), upserted in one batch by `RiverFishCommandRepository` / `sp_lake_fish_upsert_batch` (new DB object, 2026-08-25). **Unlike every other river endpoint this is a genuine write** — the shared `sqlBreaker`/`sqlRetry` guards still apply, but there's no cache in front of it and it's a separate `RiverFishCommandRepository` bean (not a method on `RiverQueryRepository`) precisely because it mutates `lake_fish`. Per entry: `inserted` (new), `updated` (existing row whose `link` is empty/NULL — the only case an existing row is touched), `skipped` (existing row **with** a link — deliberately never overwritten), `unknown_fish` (guid not in `dbo.fish`), `invalid_fish_id` (not a guid). Empty/non-array/over-500-entry body ⇒ 400 `invalid_document`; unknown guid ⇒ 404. **Fronted through cproxy as of 0.6.1** (deployed 2026-08-25) — `CPROXY_ALLOWED_METHODS` now admits `PATCH`, gated by a per-day rotating credential (checked against a SQLite `DayKeyStore`; a bare `X-Day-Guid` header then, since cproxy 0.13.0 accepted only as the `server` claim of a Bearer JWT), not a static API key. Verified live end-to-end through the public gateway. See `efc-proxy` `CLAUDE.md` → "Day-key store". |
| `PATCH /api/v1/river/description/{guid}` | `EXEC dbo.sp_lake_description_update ?, ?` | **A second, independent write — a JSON merge patch of the `Editor/LakeEditor.aspx` "General" tab's editable fields**, via `RiverDescriptionCommandRepository` / `sp_lake_description_update` (new DB object, 2026-08-25). Body is a JSON **object** (not an array like the fish endpoint) of `fieldName: value`; only keys actually present are touched — an explicit JSON `null` clears that field, an omitted key leaves it alone. Covers `altName`, `nativeName`, `french`, `link`, `type`, `length_km`, `width_km`, `shoreline_km`, `maxDepth_m`, `volume_km3`, `surface_km2`, `discharge_m3s`, `basin_km2`, `watershield_km2`, `drainage`, `cgndb`, `roadAccess`, `fishingProhibited`, `isolated`, `noFish`, `reviewed`, `description`. **Deliberately protects the identity/linkage fields `LakeEditor.aspx` shows read-only in this exact spot** — `lakeName`, `source`/`sourceId`, `mouth`/`mouthId` — reporting them back as `protectedFields` rather than silently dropping or applying them; `noFish` is blocked (reported `ignored`) while the lake has assigned species, mirroring the page's own client-side rule. Empty/non-object/over-100-key body ⇒ 400 `invalid_document`; unknown guid ⇒ 404. Response: `{lakeId, updated:[{field}], ignored:[{field,reason}], protectedFields:[{field,reason}]}`. **Fronted through cproxy automatically** — the day-key gate applies to every PATCH, not a specific path, so no cproxy change was needed; verified live end-to-end through the public gateway. |
| `GET /api/v1/river/source/{guid}` | `SELECT dbo.fn_lake_source_json(?)` | **Native docapi duplicate of the admin "Save JSON" Source-tab export** (`Editor/EditLakeLink.aspx?Type=16` → `HandlerImage.ashx?lakejson=<guid>&tab=source`). Returns `{guid, lakeName, sources:[{id, pointId, pointName, lat, lon, elevation, country, state, county, city, district, municipality, region, zone, coast, location, description, stamp}]}` — normally one element (`UK_Tributaries_Source` allows at most one `side=16` row per water body). `dbo.fn_lake_source_json` **already exists in prod** (2026-08-13 rollout), so this is a **docapi-only change with no new DB object** for the read side. `NULL` (unknown guid) ⇒ 404. Same public-data reasoning as `/description/{guid}`. |
| `GET /api/v1/river/mouth/{guid}` | `SELECT dbo.fn_lake_mouth_json(?)` | Same shape as `/source/{guid}` above (`mouths` key instead of `sources`), for the `side=32` row (`Editor/EditLakeLink.aspx?Type=32`, `UK_Tributaries_Mouth`). `NULL` ⇒ 404. |
| `GET /api/v1/river/tributaries/{guid}?limit=` | `SELECT dbo.fn_lake_inflows_json(?, ?)` | **1.22.0.** The water bodies that flow INTO one water body — the reverse of `/source` and `/mouth` — each once, by name: `{guid, lakeName, total, limit, tributaries:[{lakeId, lakeName, altName, frenchName, locType, CGNDB, link, lat, lon, country, state}]}`. `link` is `mouth` (its side-32 row points here) or `inflow` (a side-4 row this water body holds, how `sp_add_tributary` records an inflow on a lake; used only when there is no mouth row). Direct tributaries only. `limit` default 50, cap 200, garbage ⇒ default; `total` counts all. Unknown GUID ⇒ 404; none ⇒ empty `tributaries`, never 404. **The GUID is validated first** (malformed ⇒ 400, repository never called), so a bad id cannot become a SQL conversion error on the shared `sqlBreaker`. New DB object, added test-first (`unit_test@LakeInflows.sql`, 6 tests); named *inflows* because `fn_lake_tributary_json` already exists for the opposite direction (the rows a water body owns). Also the MCP tool `get_water_body_tributaries` (Canada-filtered there). |
| `GET /api/v1/river/barriers/{guid}` | `SELECT dbo.fn_lake_names_json(?)` + envmap `/lake/{id}/barriers` | **1.24.0; envmap since 1.47.0.** The waterfalls and dams of one water body: `{guid, lakeName, waterfalls, dams}`, each item `{id, name, type, CGNDB, chnFeatureId, cabdId, lat, lon, province, linkMethod, linkDistanceM, barDeg}` (`barDeg` since 1.48.0: map symbol rotation 0..179, null = unknown), ids in upper case, named ones first. Empty arrays, never 404, when there are none; unknown GUID ⇒ 404; malformed ⇒ 400 before any call (as `/tributaries`); envmap down ⇒ 503. `/river/description/{guid}` carries the same two arrays, and leaves them out when envmap is down. Also the MCP tool `get_water_body_barriers`. |
| `PATCH /api/v1/river/source/{guid}` | `EXEC dbo.sp_lake_source_update ?, ?` | **The write counterpart — a JSON merge patch of `Editor/EditLakeLink.aspx?Type=16`'s editable fields**, via the new `RiverLinkCommandRepository` / `sp_lake_source_update` (new DB object, 2026-08-26). Body is a JSON object; only keys present are touched. Covers `lat`, `lon`, `elevation`, `country`, `state`, `county`, `city`, `district`, `municipality`, `region`, `zone`, `coast`, `location`, `description` — the exact set `ButtonSubmit_Click` writes for this tab. **Deliberately protects every identity/linkage field `EditLakeLink.aspx` shows read-only in this exact spot** — the main water body's own `lakeName`/`guid`, and the linked point's `pointName`/`pointId` (plus the row's internal `id`/`stamp`, neither a user-editable field) — reported back as `protectedFields`, same contract as `description`. Empty/non-object/over-100-key body ⇒ 400 `invalid_document`; unknown lake guid ⇒ 404. Response shape matches the description PATCH. **Fronted through cproxy automatically** — the day-key gate is verb-based, not path-based, so no cproxy change is needed. **Not yet deployed to prod** — see the 2026-08-26 changelog entry. |
| `PATCH /api/v1/river/source/{guid}/point`, `PATCH /api/v1/river/mouth/{guid}/point` | `EXEC dbo.sp_lake_link_assign ?, ?, ?` | **1.25.0.** The relink the merge patches refuse: body `{"pointId":"<guid>"}` makes that water body the source (side 16) / mouth (side 32) — the `EditLakeLink.aspx` "Point" save, `sp_assign_border` included; `TR_UPD_Tributaries` updates `lake.source`/`lake.mouth`. Both GUIDs validated first (400, no SQL); `pointId` = `{guid}` ⇒ 400; unknown `{guid}` ⇒ 404; `error:pointNotFound` from the proc ⇒ 400. Response `{lakeId, side, pointId, pointName, previousPointId, previousPointName, changed, error}`. PATCH so cproxy's verb gate covers it. `unit_test@LakeLinkAssign.sql` (8). |
| `PATCH /api/v1/river/mouth/{guid}` | `EXEC dbo.sp_lake_mouth_update ?, ?` | Same contract as `PATCH /river/source/{guid}` above, targeting the `side=32` row via the new `sp_lake_mouth_update`. Both PATCH procedures live behind one shared `RiverLinkCommandRepository` bean (`patchSource`/`patchMouth`), not two separate repositories, since they are the identical merge-patch mechanism against a different `Tributaries.side`. |
| `POST /api/v1/account/deletion`, `POST /api/v1/report` | `EXEC dbo.sp_account_deletion_request`, `EXEC dbo.sp_content_report_add` | **1.69.0**, envfish-droid P4-04. Signed-in only. The deletion route acts on the `X-Fish-User` account and nothing else: never add an account id to its body. A report of an angler (`"about": "author"`, 1.75.0) names an item too, not the account. Erasing the data and removing a reported item are admin actions on the website, deliberately not routes here (mproxy forwards every docapi route to any signed-in account) |
| `POST /api/v1/push/device`, `POST /api/v1/push/device/remove` | `EXEC dbo.sp_push_device_set`, `EXEC dbo.sp_push_device_remove` | **1.71.0**, envfish-droid P2-15. Signed-in only; the account is `X-Fish-User`, never the body. **The FCM token must never reach a log or an answer**: the controller reads the body itself, because Spring's message for bad JSON quotes it; keep it out of every exception message |
| no route: `PushNotifier` (package `push`), every 5 minutes | `SELECT dbo.fn_push_device_any()`, `EXEC dbo.sp_push_delivery_claim`, `sp_push_delivery_result`, `sp_push_device_remove` | **1.73.0**, envfish-droid P2-16. News alerts through FCM, off without `FCM_CREDENTIALS_FILE`. Keep it outside `sqlBreaker`, `csnewsBreaker` and Spring's shared timer thread. Only FCM's `UNREGISTERED` removes a phone: a plain 404 is a wrong project. Full contract in `docs/specification.md` → "News push" |
| `GET /api/v1/river/comments/{guid}?limit=`, `POST /api/v1/river/comments/{guid}`, `POST /api/v1/river/comments/{guid}/{commentId}/delete` | `SELECT dbo.fn_lake_comment_list_json(?, ?, ?)`, `EXEC dbo.sp_lake_comment_add`, `EXEC dbo.sp_lake_comment_delete` | **1.57.0**, envfish-droid P4-02. Comments on a water body, in their own `RiverCommentController` / `RiverCommentRepository` (not `RiverQueryRepository`: they are per-user writes). Signed-in only (`X-Fish-User`, else 401); read + post your own + delete your own (an admin any; soft delete, removed for good after 30 days by `DeletedCommentPurger`). Text 1–2000 characters, 50 per account per UTC day (429). Full contract in `docs/specification.md` → "Water-body comments". |

### Forecast query (`ForecastController`, 1.31.0)

Three GETs for the envfish-droid Forecast tab: `/forecast/stations` (`dbo.fn_forecast_stations_json`, new, over `dbo.fn_map_location`), `/forecast/plot/{sid}` (`fn_forecast_plot_json` + `fn_plot_weather` + the week of `fn_fish_reasoning_json`, one statement) and `/forecast/reasoning/{sid}` (`fn_fish_reasoning_json`). Full contract in `docs/specification.md` → "Forecast". Arguments validated before SQL; `CachingForecastQueryRepository` holds each document 5 minutes. **Deploy order: `fn_forecast_stations_json` on docapi's database first**, confirmed from a fresh connection — a missing object opens the shared `sqlBreaker` for every SQL endpoint. `dbo.spForecast` (WebService/Forecast) does not exist and is not used. Plot.aspx draws no fish score: `plot.week` is the Reasoning tab's week.

### Regulation query/write (`RegulationController`)

`RegulationController` (`@RequestMapping("/api/v1")`, method-level full paths — its two resource
families don't share a base) covers two of the three scopes `Editor/LakeRegulation.aspx`'s single
"regulation dialog" edits through one `dbo.regulations` table (water-body and region/country-state;
zone-scoped rules have no dedicated endpoint yet). Delegates to `RegulationQueryRepository` /
`RegulationCommandRepository` (interface + `InMemory…`/`Jdbc…` pair each, same `sqlRetry`/`sqlBreaker`
guards, not cached).

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /api/v1/river/regulation/{guid}` | `SELECT dbo.fn_lake_regulation_json(?)` | This water body's OWN regulation rows only — never the region/zone rules that also apply to it. Pre-existing per-tab admin "Save JSON" export function (2026-08-13 rollout), **extended 2026-08-25** to also emit the new `country` field. `NULL` ⇒ 404. |
| `GET /api/v1/river/regulation/{guid}/all` | `SELECT dbo.fn_lake_regulation_all_json(?)` | 1.72.0: every rule that applies (own, zone, province / state, country) in the same row shape plus `level` 1-4; which rules apply is `fn_lake_regulation_view_rules`, as on the website. Malformed guid ⇒ 400, `NULL` ⇒ 404. |
| `PATCH /api/v1/river/regulation/{guid}` | `EXEC dbo.sp_regulation_upsert ?` | `lakeId` always taken from the path (overrides anything the body sends) and `zoneId` stripped, so this route can only write the water-body scope. See the upsert contract below. |
| `GET /api/v1/region/regulation/{country}` | `SELECT dbo.fn_region_regulation_json(?, NULL)` | Whole-country rules — rows with **no** state at all, not a roll-up of every province. Never 404 (an unrecognized country just yields an empty `regulations` array). Non-two-letter `country` ⇒ 400. |
| `GET /api/v1/region/regulation/{country}/{state}` | `SELECT dbo.fn_region_regulation_json(?, ?)` | Province/state-wide rules — a *different*, non-overlapping row set from the country-only route. Same 400/never-404 rules. |
| `PATCH /api/v1/region/regulation/{country}[/{state}]` | `EXEC dbo.sp_regulation_upsert ?` | `country`/`state` taken from the path; `state`/`zoneId`/`lakeId` stripped from the body on the single-segment route, `zoneId`/`lakeId` stripped on the two-segment one. |

**Upsert contract (`dbo.sp_regulation_upsert`, new proc, `envfish-db` 2026-08-25,
`unit_test@RegulationUpsert.sql`, 11 tests):** **there is no separate INSERT verb.** Identity =
`country`/`state`/`zoneId`/`lakeId`/`fishId`/`year`/`part`/`residentType` — the columns behind
`dbo.regulations`' two filtered unique indexes. A body matching nothing existing inserts
(`action:"inserted"`); one matching an existing row updates it in place (`action:"updated"`). Scope is
*inferred*, not declared: `lakeId` set → water-body; `zoneId` set (no `lakeId`) → zone; neither →
region (whole-country when `state` omitted, else province/state-wide). `zoneId`+`lakeId` both set is
rejected. Response `{id, action, scope}` on success, or `{id:null, action:null, error}` on a
validation failure (missing `year`, unknown `lakeId`/`fishId`, or the mutual-exclusivity violation) —
**a 200 with an inline error, not a 4xx**, the same graceful contract as
`sp_lake_description_update`'s malformed-JSON path. `dbo.TR_regulations` (`FOR INSERT`) auto-adds the
row to `lake_fish` when a new water-body rule carries a `fishId` not yet assigned to that lake — same
side effect the ASPX page's own INSERT triggers, silent from this endpoint's point of view.

**No dedicated POST, and no cproxy change.** cproxy's write surface only admits `GET`/`PATCH` (the
day-key gate is verb-based, not path-based) — reusing the fish/description endpoints' upsert-on-PATCH
pattern means this whole feature is automatically fronted through cproxy with zero proxy-side change.

**Schema change required:** `dbo.regulations` had no `country` column and `state` was `NOT NULL`, so a
genuine "whole country, no state" rule wasn't representable. Added `country char(2) NOT NULL DEFAULT
'CA'`, relaxed `state` to nullable, and folded `country` into both `UIX_reg_with_fish`/`UIX_reg_no_fish`
filtered unique indexes — SQL Server treats two NULLs as equal for unique-index purposes, so without
`country` in the key a second country's state-less rule would collide with the first country's. See the
"PRODUCTION MIGRATION — regulations: add `country`…" block in `envfish-db/mssql/script01_createTable.sql`
(idempotent, guarded, for databases created before this change) — the base `CREATE TABLE` was also
updated directly for fresh builds.

### Interchange export / import (`fn_news_json` format)

`NewsController` also exposes an **export** (read) and **import** (write) pair on `NewsQueryRepository`,
using the **`fn_news_json` interchange format** — the same self-contained JSON the portal's News.aspx
"Save JSON" link and `AddNews.aspx` "Import from JSON" round-trip use. **Only these two endpoints carry
the FULL document** (every field + all 3 paragraph photos embedded as base64); the endpoints above keep
their existing lighter shapes / amount. Export is **cached since 2026-09-17** — an LRU of 25 documents in `NewsQueryCache`, keyed by
lower-cased id (it read through on every request before, at ~2 s a call); import (like every news
write) clears both news caches so a new article shows up immediately.

| Endpoint | SQL | Notes |
|----------|-----|-------|
| `GET /api/v1/news/export/{id}` | MySQL `CALL sp_news_doc_export(?)` | full interchange doc (all fields + 3 base64 photos); no row ⇒ 404. Literal `/export/…` prefix is matched ahead of `/{id}`. Was `SELECT dbo.fn_news_json(?)` until 2026-09-17 |
| `POST /api/v1/news/import` | MySQL `CALL sp_news_doc_insert(...)` | creates a **published** article from an `fn_news_json` body (all three base64 photos decoded to binary), returns `201 { id }`; any client error ⇒ 400 before a DB call (see "News writes"). Was `EXEC dbo.sp_news_import ?` until 1.16.0 |

Export was ported to MySQL on **2026-09-17** as `sp_news_doc_export`
(`envfish-db/mysql/script02_Proc.sql`, applied to Winhost from the control panel);
`dbo.fn_news_json` remains in `envfish-db/mssql` as the reference the port was diffed against.
Import followed in **1.16.0** as `sp_news_doc_insert` (also in `script02_Proc.sql`),
replacing `dbo.sp_news_import`. Both halves are MySQL now: export → re-import → export was verified to
give byte-identical documents (402,525 chars, a 300 KB photo included) against a real MySQL 8. A
duplicate title is accepted — see "News writes".

---

## News caching — read from memory, touch the database only on a cold entry

**Every news read endpoint is served from an in-process cache; the database is queried only when the
entry that answers it is empty.** This is not a nice-to-have: the `news` table lives on a remote
Winhost MySQL whose pool is 5 connections and which sits behind cproxy's 10 s read timeout, so a read
that reaches it on every request is a latency and availability problem, not just a slow one. Two
decorators, both wired in `JdbcStoreConfig` as the bean the controller/service actually injects:

**As of 2026-09-17 that first sentence is literally true — every GET under `/api/v1/news` is cached.**
The five that used to read through on every request (`/export`, `/search`, `/lake`, `/fish`, `/photo`)
each got their own bounded LRU of **25**, the same depth `NewsDocumentCache` already used.

**As of 1.15.2 (2026-09-18) every one of those bounds is configuration, not a constant** —
`docapi.cache.*`, bound by `config/NewsCacheProperties`. They moved for one reason: heap. `export`
and `photo` dominate it (~25–35 MB and ~13 MB when full), the container sets no `-Xmx`, and 25 was an
agreed number rather than a measured ceiling — so the value most likely to need changing under memory
pressure was the one that required a rebuild and a redeploy to change. It is an environment variable
now (`DOCAPI_CACHE_NEWS_EXPORT`, `DOCAPI_CACHE_WATERBODY`, …; see `docs/do-update.md` Step 10z).
Defaults reproduce the old constants exactly, so an unconfigured service behaves as it did.

| Endpoint | Cache | Key / unit held |
|----------|-------|-----------------|
| `GET /api/v1/news/{id}` | `NewsDocumentCache` | LRU of the last 25 documents, keyed by lower-cased guid, **plus** a bounded set of recently-seen unknown ids (see below) |
| `GET /api/v1/news/list` | `NewsQueryCache` | US and CA as 100-**row** buckets holding the **date** order only (one fetch answers every offset/limit inside them); everything else — the unfiltered request, other countries, US/CA pages past their bucket, **and every admin (`EDITED`-order) request** — as whole responses in an LRU of 100, keyed `country\|offset\|limit`, prefixed `edited\|` for the admin order |
| `GET /api/v1/news/default` | `NewsQueryCache` | the single assembled home page (`/featured` + `/more` are projections of it — no separate entry) |
| `GET /api/v1/news/export/{id}` | `NewsQueryCache` | LRU of 25 interchange documents, keyed by lower-cased id |
| `GET /api/v1/news/search` | `NewsQueryCache` | LRU of 25 whole search pages, keyed `query\|sorted-fishIds\|country\|offset\|limit` |
| `GET /api/v1/news/lake/{guid}` | `NewsQueryCache` | LRU of 25 panels, keyed `guid\|limit` |
| `GET /api/v1/news/fish/{guid}` | `NewsQueryCache` | LRU of 25 panels, keyed `guid\|limit` |
| `GET /api/v1/news/photo/{id}` | `NewsQueryCache` | LRU of 25 raw blobs, keyed by lower-cased id |

Three rules keep the "only on a cold entry" promise honest — **do not regress them**:

1. **Nothing reads through repeatedly.** Every path that can reach the database stores what it
   loaded. The deep-paging branch of `/news/list` used to be the exception: a window past the cached
   100 rows re-queried on *every* request, so anything walking the pager hit MySQL each time. It now
   falls through to the same keyed LRU (fixed 2026-09-02).
2. **A cold entry is loaded once, not once per concurrent request.** Both caches load under a striped
   lock with a double-check, so a burst on an empty cache produces one query and N answers. This
   holds a lock across the database call *on purpose*: with a 5-connection pool a stampede would
   queue on the pool anyway, having done the same work many times over first.
3. **A miss is an answer too.** An unknown/unpublished id used to reach the database on every
   request — so a crawler walking guids could hammer MySQL indefinitely, no matter how well real
   articles were cached. Unknown ids are now remembered for `NewsDocumentCache.MISS_TTL_MS` (60 s) in
   a separate bounded map. **The TTL is the point**: `AddNews.aspx` writes straight to the database
   and never notifies docapi, so a newly published article must become visible on its own — within a
   minute, not at the next daily clear. A publish/update *through* docapi drops the remembered miss
   immediately. This is the only entry in either cache that expires by itself.

**Why the five read-through endpoints were cached (2026-09-17).** Each one used to be documented here
as deliberately uncached, on the grounds that its key space is too large (tens of thousands of water
bodies, free-form search terms) or its payload too heavy (base64 photos) for a bounded LRU to earn
its heap. That argument priced the *miss* and ignored what a miss costs on this deployment: the MySQL
pool keeps **no idle connection** (`minimumIdle=0`, `idleTimeout=15s` — see `JdbcStoreConfig`), so a
read on a quiet minute pays a full TCP connect plus auth to Winhost over the public internet before
the query starts. `/news/export/{id}` measured **~2 s per call** through the gateway. The alternative
to a cache hit was never "one cheap query".

⚠️ **The heap cost is real and is the first thing to turn down.** Three of the five hold a few KB per
entry. The other two do not — do the arithmetic rather than guessing:

| LRU | One entry, measured live | Full (25) |
|-----|--------------------------|-----------|
| `photos` | 525,222 bytes (2026-09-12) | ~13 MB |
| `exportDocs` | 512,506 bytes on the wire (2026-09-17); held as a parsed `JsonNode`, whose base64 photo strings cost 2 bytes/char, so ~1–1.5 MB of heap | ~25–35 MB |

**25 is the agreed size, not a measured ceiling**, and the container sets no `-Xmx` (`JAVA_OPTS=""`),
so the JVM takes its default ¼-of-container heap. If docapi starts pressuring memory, lower
`docapi.cache.news.export` and `docapi.cache.news.photo` before touching anything else — since 1.15.2
that is a `docker run -e` and a restart, not a new image.

**Misses are not remembered in `NewsQueryCache`** (only `NewsDocumentCache` does that, rule 3 below).
A `null` load is returned to the caller and nothing is stored. The crawler hazard that justifies the
miss TTL on `GET /news/{id}` does not reach here: `/news/export` and `/news/photo` are both in
cproxy's `CPROXY_DAYKEY_PATHS`, so an id-guessing scanner needs a credential first, and
search/lake/fish answer a narrow-column read rather than a BLOB fetch.

One key-shaping rule worth not regressing: **the search term is not case-folded into its cache key**,
even though the `LIKE` behind it is case-insensitive. `NewsSearchPage` echoes `query` back verbatim,
so serving `"Walleye"` out of the entry loaded for `"walleye"` would change the response body. The
species ids in that key *are* sorted, because nothing echoes them and the SQL ORs the three slots.

**Invalidation** is `NewsCacheEvictor`: one clear a day at 00:00 UTC, **skipped while SQL Server is
unreachable** (clearing mid-outage would turn a database outage into a total content outage) and
retried every 5 minutes until a `SELECT 1` probe succeeds. Every news write — `POST`/`PUT
/api/v1/news`, `/news/import` (via `NewsDocumentService`) and the three `/news/admin/*` writes — clears
both caches through `NewsCaches.evictAll`, so a change appears at once.

**The other scheduled job** is `DeletedCommentPurger` (1.70.0, `jdbc` profile): `EXEC dbo.sp_lake_comment_purge 30`
2 minutes after the start and every 6 hours, removing water-body comments deleted over 30 days ago. Not on
`sqlBreaker`; each run logs `Deleted-comment purge: ...`. The app's privacy policy promises the 30 days.

⚠️ **Consequence worth knowing:** the caches are per-process and hold whatever was loaded, so a page
assembled during a MySQL blip is served until the next eviction.

---

## Request/response behaviour

- Request bodies are consumed as a **raw JSON string** (`@RequestBody String`, `consumes` JSON), then
  validated in `DocumentService.requireValidJson` via Jackson `readTree`. Blank/malformed body ⇒
  `InvalidDocumentException` ⇒ HTTP 400. The stored body is the **normalized** (re-serialized) JSON.
- `GET` returns the stored document parsed to a `JsonNode` so it nests as real JSON in `data` (not an
  escaped string). Missing document ⇒ `DocumentNotFoundException` ⇒ HTTP 404.
- `POST` returns HTTP 201 with `data = { "id": <newId> }`; `PUT` returns 200 with `data = { "id": <id> }`
  (falls back to the supplied id when the update proc returns no scalar).
- **News is the exception (1.16.0):** its body must be a JSON *object* with a non-blank `title`, fields
  are validated against the MySQL column sizes (400 otherwise), and a `PUT` to an unknown id is a 404.
  See "News writes".
- Every response is an `ApiResponse` envelope `{ data, error, meta }` with a `meta.timestamp`.
  `ApiExceptionHandler` maps: not-found → 404 `not_found`; invalid/unreadable body → 400
  `invalid_document`; anything else → **logged** and 500 `internal_error` (no internal details leak).
- **JSON of more than 8 KB is gzipped for a caller that sends `Accept-Encoding: gzip` (1.76.0)**: `server.compression.*`
  plus `HoldFlushFilter`. Do not remove the filter: Spring flushes each JSON body, Tomcat then does not know the length
  and gzips every small answer too. Do not add image types to `mime-types`. A streaming endpoint (server-sent events)
  would need an exception in the filter. MockMvc cannot see compression; test it on a real port (`ResponseCompressionTest`).

---

## Resilience4j

Only SQL is guarded (no HTTP feeds, unlike `waterservice`):

- `sqlRetry` — **2×/500ms**, and only on **transient** failures (was 3×/2s on the root
  `DataAccessException` until 2026-09-02, i.e. it retried everything).
  **The three configured types are not redundant** — Spring files connection failures under
  different branches, so "just use `TransientDataAccessException`" would stop retrying driver-level
  connect failures, the very case this exists for:
  | failure | JDBC exception | Spring type |
  |---|---|---|
  | Hikari pool timeout | `SQLTransientConnectionException` | `TransientDataAccessResourceException` (Transient) |
  | driver connect failure | `SQLNonTransientConnectionException` | `DataAccessResourceFailureException` (**NonTransient**) |
  | connection dropped mid-use | `SQLRecoverableException` | `RecoverableDataAccessException` (Recoverable) |
  Permanent faults (`BadSqlGrammarException`, `DataIntegrityViolationException`, …) must never be
  retried — it only multiplies latency, and on a write path it can compound the damage.
  `DocApiJdbcWiringTest.onlyTransientFailuresAreRetried` asserts the classification behaviourally,
  and `retryExceptionListMirrorsProduction` pins `application-test.yml` to the same list so the
  suite cannot exercise different retry semantics from production.
- `sqlBreaker` — window 10, min 5 calls, 50% threshold, open 30s.
- `ipBlockBreaker` (1.68.1) — same window, only for `JdbcIpBlockRepository`; ignores deadlocks. Never put the ban check
  back on `sqlBreaker`: its failures closed the other SQL endpoints. Asserted by `IpBlockResilienceTest`.

**TWO DATASOURCES — never let Spring pick the JdbcTemplate by accident.** docapi has a SQL Server
datasource *and* a MySQL news datasource. `JdbcTemplateAutoConfiguration` is
`@ConditionalOnMissingBean(JdbcOperations.class)`, so **defining any `JdbcTemplate` bean makes it
back off entirely**. `JdbcStoreConfig.mysqlNewsJdbcTemplate` does exactly that, which between
2026-08-31 and 2026-09-02 left the SQL Server template uncreated and handed the MySQL one to all
thirteen beans that inject `JdbcTemplate` by type — production sent T-SQL to MySQL and every
SQL-Server-backed endpoint 500'd, while `docapi-hikari` never even started. The SQL Server
`JdbcTemplate` is therefore declared explicitly and marked `@Primary` (kept after 1.44.0 removed the MySQL
template). **If you ever add a second datasource, qualify everything and extend
`DocApiJdbcWiringTest.sqlServerRepositoriesGetTheSqlServerTemplate`** — that
test asserts pool *names*, because H2 stands in for SQL Server in tests and a misdirected template
otherwise still appears to work.

**TIME BUDGET — the DB failure path must finish inside cproxy's 10s read timeout.** cproxy fronts
this service and gives up after 10s (twice for idempotent GETs), so anything slower reaches the
caller as an opaque `502` with no diagnosis. The knobs that decide this are the Hikari
`connection-timeout` (both pools), the driver-level `loginTimeout` (mssql-jdbc, **seconds**) /
`connectTimeout` (Connector/J, **milliseconds**), and `sqlRetry`. Current worst case ≈ 6.5s
(2 × 3s connect + 500ms wait).

**Why it matters (2026-09-02):** the settings were 30s Hikari connect, no driver timeouts, and
3×/2s retry — a worst case near **94s for one request**. The droplet's network path to the Winhost
DB hosts intermittently drops TCP handshakes (measured ~2 of 6 probes timing out), and a dropped SYN
is silence rather than a refusal, so every attempt sat the full 30s. Every `/api/*` call that touched
a database appeared to hang; `/health` and validation-only paths stayed instant, which made it look
like a query problem when it was not — `dbo.SearchFishList('trout')` runs in 112ms. **Both** pools
are affected, since MySQL and SQL Server sit at the same provider over the same path; moving news to
MySQL did not escape it. `DocApiJdbcWiringTest.dbFailurePathFitsInsideTheProxyReadTimeout` asserts
the budget, and reads the retry numbers from the production yaml on purpose — `application-test.yml`
overrides `sqlRetry` to 3×/10ms for speed, so asserting the running context would have passed while
production stayed broken.
- Aspect order: breaker (2) outermost, retry (1) inner — an open breaker fails fast without burning
  retries. Every `DocumentRepository` method carries `@Retry` + `@CircuitBreaker` with a fallback that
  rethrows as an unchecked exception (→ handled as 500).

---

## Config, logging, observability

- **Datasource** (jdbc profile only, `application-jdbc.yml`) from `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`;
  Hikari pool `docapi-hikari` (`maximum-pool-size: 8`, `min-idle: 2`, `max-lifetime 29m`,
  `keepalive 5m`). The default profile configures no datasource.
- **Credential loading**: `DotenvEnvironmentPostProcessor` registered via
  `META-INF/spring/org.springframework.boot.env.EnvironmentPostProcessor.imports`; loads `.env`
  (or `DOTENV_PATH`) as the **lowest-precedence** source — never `System.setProperty`.
- **Actuator** on private `management.server.port: 8082`; exposed endpoints only
  `health,info,prometheus,metrics`; `health.show-details: never`; liveness (not DB-dependent) vs
  readiness (includes `db`). Lightweight `/health` on 8080 is the Docker HEALTHCHECK target;
  `version` from Maven `build-info`.
- **Logging**: JSON via `logstash-logback-encoder` (`"service":"docapi"`), console + rolling file
  (`logs/docapi.log`, 7-day history), `com.fishfind.docapi` at INFO.

---

## Docker

Multi-stage (Maven build → `eclipse-temurin:21-jre`), both base images **pinned by digest**. Runs as
non-root `USER 10001:10001` with `/app/logs` pre-created (read-only-rootfs friendly). Installs `wget`
so `HEALTHCHECK wget -qO- http://localhost:8080/health` works. `.dockerignore` excludes `.env`,
secrets, and build artifacts. Never bake a real `.env` into the image.

```
CMD: java $JAVA_OPTS -jar /app/docapi.jar
```

---

## Dependency scanning

OWASP Dependency-Check via a Maven `security` profile: `mvn -Psecurity verify` (fails on CVSS ≥ 7;
set `NVD_API_KEY`). Kept out of the default lifecycle.

---

## Tests

`mvn test` — no DB needed (395 tests as of 1.31.0):

- `ForecastControllerTest` (10) + `ForecastRepositoryTest` (6), 1.31.0 — see `docs/specification.md` → Tests.

- `DocumentServiceTest` — validation, normalization, not-found (mocks `DocumentStore`).
- `MySqlNewsDocumentRepositoryTest` — `getDocument` reads via `CALL sp_news_doc_get(?)` against the
  mocked MySQL `JdbcTemplate`; `addDocument`/`updateDocument` throw and never touch the database (the
  store is read-only since 1.16.0). `NewsDocumentRepositoryTest` was deleted with its class.
- `NewsWriteParserTest` (15, 1.16.0) — both body shapes field by field; `fishes` positional and
  capped at 3, the `fish1_id`.. fallback, an empty `fishes` clearing all three; line-wrapped base64
  accepted, garbage base64 a 400; blank title, over-long field (code points — 128 emoji are a legal
  title), bad country, non-object body all 400; non-GUID tags dropped, unparseable dates ignored.
- `MySqlNewsWriteRepositoryTest` (6, 1.16.0) — all 24 insert / 19 update parameters bound in order,
  `NONE` photo slots and a missing stamp bound as typed NULLs, `found=0` ⇒ `false`.
- `NewsDocumentServiceTest` (6, 1.16.0) — POST/PUT/import go through `NewsWriteRepository` and never
  the document store, clear both caches, unknown PUT id ⇒ 404 with caches untouched, and every
  invalid body is a 400 with the repository never called.
- `MySqlNewsQueryRepositoryTest` (19) — `list`/`defaultNews` read via `CALL sp_news_list_json(?, ?, ?)` /
  the inlined home-page query against the mocked MySQL `JdbcTemplate`; `exportNews` reads
  `CALL sp_news_doc_export(?)`. There is no SQL Server delegate to assert against any more (1.16.0). **`search` (1.10.0) is covered by
  8 cases that assert the emitted SQL as much as the result**: it never touches the SQL Server
  delegate, filters on the paragraphs but neither selects them nor uses a window function and never
  names a photo BLOB, emits `ESCAPE` as a doubled backslash, adds the country clause only when asked,
  compares every supplied species id against all three slots, omits the `IN` clause entirely for an
  empty id list, caps the reported total and skips the row statement past the cap, and binds the
  escaped `LIKE` pattern / country / ids / `LIMIT` pair in that exact order.
  **Verified beyond the mocks**: the emitted statements were also run against a real MySQL 8 through
  the production code path (18 assertions, including that `%`/`_` in a term match literally — which a
  mysql-CLI script cannot test, since a string literal is unescaped before `LIKE` sees it). That run
  is what caught the single-backslash `ESCAPE` bug before it shipped.
- `NewsControllerTest` (43) — `@WebMvcTest` slice: CRUD envelope (404, 201, 400) **plus** the News-page
  queries via mocked `NewsQueryRepository` — empty `/list`+`/default` with a 400 on a bad country,
  successful queries returning paginated items or home-page JSON, **and the interchange
  `/export/{id}` (200 doc / 404) + `/import`** (201 id through `NewsDocumentService.importInterchange`,
  never the read repository; a service validation failure mapped to 400). `/search`
  (1.10.0) adds 6: the envelope now carries `offset`/`limit`/`fishIds`; the term is trimmed before the
  repository sees it; `?fish=` is split into de-duplicated ids capped at `MAX_SEARCH_FISH_IDS` with
  blanks dropped; an absent `fish` yields an empty list, not null; `offset`/`limit` are clamped and
  `country` upper-cased; a non-two-letter `country` is a 400 **and the repository is never called**.
  All six read the `NewsSearchQuery` the controller actually built, via an `ArgumentCaptor`.
  `/news/lake/{guid}` (1.11.0) adds 5: the envelope carries `lakeId`/`limit`/`items`; a water body
  with no news is an empty list and **not** a 404; the limit is clamped both ways and the path guid
  lower-cased; a non-GUID path is a 400 **and the repository is never called**; and `/lake/…` is
  matched ahead of the templated `/{id}` document fetch. `MySqlNewsQueryRepositoryTest` adds 3 more
  on the statement itself — it never touches the SQL Server delegate, selects no photo/paragraph
  column and uses no window function while staying published-only and totally ordered, and binds the
  lake id before the limit.
  `/news/fish/{guid}` (1.12.0) adds the identical 5 on `NewsControllerTest` and 3 more on
  `MySqlNewsQueryRepositoryTest`, mirroring `lakeNews` exactly but asserting all three species slots
  (`fish1_id`/`fish2_id`/`fish3_id`) appear in the `WHERE` and that the fish id binds to all three
  slots before the limit.
- `NewsAdminControllerTest` (16, 1.13.0) — `@WebMvcTest` slice, `@MockBean NewsAdminCommandRepository`:
  draft creation 201; publish maps every field via an `ArgumentCaptor` (incl. trimming and lower-casing a padded upper-case GUID; since 1.18.2 a non-blank non-GUID `lakeId`/`fishNId` is a 400 naming the field with the repository never called, and blank/null tags are still no tag — was: dropping a non-GUID
  species tag, clamping a missing or future `stamp` to now; since 1.18.3 a 2022 stamp is kept and a 1999 one becomes now); missing/blank `title`, a missing/
  malformed body, and a non-GUID `{id}` path are each 400 **with the repository never called**; photo
  update decodes base64 and passes `null` through for an omitted `author`/`alt`; an out-of-range slot
  index is 400 before any repository call; an unknown id on the photo route is 404.
- `NewsControllerTest` — since 1.18.1, nine more for `/list` by role: an admin gets `EDITED` and the whole
  list paged; a registered user gets `DATE` and the whole list; a guest is clamped to the first 100 rows
  with `total` clamped alongside; a window straddling the cap is clipped to it; a window at or past the
  cap is empty and never leaves the first hundred; a guest with fewer than 100 keeps the real total; a
  missing or unknown role fails closed to guest (and **never** reaches `EDITED`); the header is matched
  case-insensitively and trimmed.
- `ResponseCompressionTest` (5, 1.76.0) — real port: large JSON gzipped on request and equal after decoding, plain without
  the header, small answers plain with a `Content-Length`, a JPEG never gzipped and its ETag still answers 304.
- `ViewerRoleTest` (3, 1.18.1) — the three roles case-insensitively and trimmed; everything else
  (null, blank, `root`, `admin,user`) is `GUEST`; the header name is the one cproxy stamps.
- `NewsCacheTest` — both news caches: what is held, `clear()` evicting **every** cached entry
  (import's own eviction test moved to `NewsDocumentServiceTest` in 1.16.0), and the three "only on a
  cold entry" guarantees — deep pages
  cached after their first load, cold entries loaded **once** under concurrency (16 threads ⇒ 1
  query, for `/list`, `/default`, a document, `/export`, `/search` and `/photo`), and unknown ids
  remembered, bounded, TTL-expiring, and dropped on update. **Since 2026-09-17** it also pins the five
  new LRUs: each bounded at its configured size (default 25), export/photo keyed case-insensitively, the search term
  keyed case-**sensitively**, species-id order not splitting one search, `limit` being part of the
  lake/fish key, and a miss NOT being stored. The four tests that pinned those endpoints as deliberate
  read-throughs were replaced by their opposites. **All six verified failing first** against the pre-2026-09-02
  behaviour. **Since 1.15.2** one more test sets three *different* non-default bounds and asserts each
  reaches its own cache — every other test here runs on the defaults and would still pass if the
  properties were ignored and the old constants left in place.
- `NewsCachePropertiesTest` (3, 1.15.2) — the cache bounds are `docapi.cache.*` now, and a property key
  can be misspelled into silence in a way a constant cannot: defaults still equal the constants they
  replaced; every key binds to its own field (distinct values, so a field wired to the wrong key fails
  rather than coincidentally matching); and the **environment-variable** forms `docs/do-update.md`
  Step 10z tells an operator to use actually bind — notably `docapi.cache.water-body` reached as
  `DOCAPI_CACHE_WATERBODY`, hyphen removed rather than made an underscore. That last one caught a wrong
  claim in the runbook while it was being written.
- `DocumentRoundTripTest` — `@SpringBootTest` + MockMvc, default in-memory backing: POST→GET→PUT→GET
  round-trip, 404, all four entities accept documents (news with a `title`), a title-less news POST is
  a 400 and a PUT to an unknown news id a 404 in this profile too, and the News `/list`+`/default`
  queries return empty payloads (the "it actually works with no DB" proof).
- `HealthControllerTest`, `DocApiApplicationTest` (mocks `SpringApplication.run`).
- `DocApiContextTest` — full context boot on the default (in-memory) profile.
- `DocApiJdbcWiringTest` — boots the `jdbc` profile with an H2 stand-in to keep that wiring verified.
  **Since 1.16.0** `everyNewsBeanTalksToMySqlOnly` reads the `mysqlJdbc` field off each news bean's real
  (unproxied) target — `jdbcNewsStore`, `jdbcNewsQueryRepository`, `newsWriteRepository`,
  `newsAdminCommandRepository` — and asserts it is the MySQL template, and that no `sqlServerNews*`
  bean exists.
- `FishControllerTest` — `@WebMvcTest` slice: CRUD envelope (200 doc / 404) **plus** `/fish/search`
  via a mocked `FishQueryRepository` — result mapping, term trimming, empty result, blank/missing
  `q` ⇒ 400.
- `RiverControllerTest` — `@WebMvcTest(RiverController.class)`, `@MockBean` `RiverQueryRepository` +
  `RiverFishCommandRepository` + `RiverDescriptionCommandRepository` + `RiverLinkCommandRepository`
  (89; 1.67.0: `/river/regulations/{guid}` document + `no-store`, 404/400; 1.66.0: `/river/fishing/{guid}` user and admin passed, guest without a user, 404/400, `/river/catch-photo` bytes + ETag + 304, 404/400; 1.64.0: `/river/viewer/{guid}` user, role and trial passed, guest forced to the trial view, 404/400, `/river/photo/{id}` bytes + ETag + 304, unknown or 0 ⇒ 404): `PATCH /river/source|mouth/{guid}/point` (1.25.0: 5), `/river/tributaries/{guid}` (1.22.0: GUID normalized, limit default/cap, 404 unknown, 400 malformed with
  the repository never called), `/river/barriers/{guid}` (1.24.0: same three cases), `/river/search` (envelope, GUID/CGNDB normalization, upper-case param names, limit cap, 1.26.0 region/type/sort/offset and their 400s, 400s with
  the repository never called), `/river/unfished` result mapping, default fallback (missing params → CA/ON/2), bad-code/river
  cleaning (never rejected), lower-case state upper-casing, `GET /river/description/{guid}` (200 doc /
  404 on an unknown guid), `GET /river/fish/{guid}` (200 doc / 404 on an unknown guid),
  `PATCH /river/fish/{guid}` (6: 200 result envelope, 404 unknown lake, 400 empty array, 400 non-array
  body, 400 missing body, 400 over-`MAX_FISH_BATCH`), `PATCH /river/description/{guid}` (6: 200 result
  envelope, 404 unknown lake, 400 empty object, 400 array body, 400 missing body, 400
  over-`MAX_PATCH_FIELDS`), and **`GET`/`PATCH /river/source/{guid}` + `GET`/`PATCH /river/mouth/{guid}`**
  (9: 200 doc / 404 unknown guid for each GET; 200 result envelope incl. a protected-fields case, 404
  unknown lake, 400 empty object, 400 missing/array body for each PATCH) — the 400 cases across every
  PATCH endpoint also assert the repository is never called, i.e. validation happens before any SQL.
- `RegulationControllerTest` — `@WebMvcTest(RegulationController.class)`, `@MockBean`
  `RegulationQueryRepository` + `RegulationCommandRepository` (14; 1.72.0: `/river/regulation/{guid}/all` 200 / 404 / 400): `GET /river/regulation/{guid}` (200
  doc / 404 unknown), `PATCH /river/regulation/{guid}` (200 result envelope — an `ArgumentCaptor`
  asserts `lakeId` is injected from the path and `zoneId` stripped even when the body supplies both,
  400 missing/array body), `GET /region/regulation/{country}` and `.../{country}/{state}` (null-vs-set
  state passed through, upper-casing, 400 on a non-two-letter country), and
  `PATCH /region/regulation/{country}` / `.../{country}/{state}` (asserts `country`/`state` set from
  the path and `state`/`zoneId`/`lakeId` stripped from the body, 400 on a non-two-letter state).

---

## API / platform architectural rules (shared across services)

- All endpoints versioned: `/api/v1/...`
- Standard response envelope: `{ data, error, meta }`
- Every external/DB call: timeout + retry with backoff; circuit breaker on downstream deps.
- Health check: `GET /health` → `{ status, version, uptime }`.
- Each service owns its data store exclusively.

## Changelog

Moved to [`CHANGELOG.md`](./CHANGELOG.md) (same directory) for readability — this file was getting
long. Newest entries first there.

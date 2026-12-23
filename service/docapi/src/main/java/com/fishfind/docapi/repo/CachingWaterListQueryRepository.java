package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Clock;
import java.util.Locale;

/**
 * Caching decorator for {@link WaterListQueryRepository} (1.58.0; no expiry since 1.58.1). The water list is stable, so
 * a document, once loaded, is served from memory until docapi restarts: switching between CA and US, states, types or
 * letters never reads SQL Server again for a key already seen. Only the LRU bounds evict. The admin last-edited link
 * is the exception, held {@link #LAST_EDITED_TTL_MILLIS}, since it changes with every edit. A {@code null} (a miss) is
 * never stored ({@link TtlLru}).
 */
public class CachingWaterListQueryRepository implements WaterListQueryRepository {

    /** The list documents never expire (1.58.1; was 10 minutes). */
    public static final long TTL_MILLIS = TtlLru.NO_EXPIRY;

    /** 1 minute. */
    public static final long LAST_EDITED_TTL_MILLIS = 60 * 1000L;

    /** One grid page is about 25 rows (~12 KB): at most ~25 MB when full. */
    public static final int MAX_PAGES = 2000;

    public static final int MAX_LETTERS = 500;
    public static final int MAX_SEARCHES = 200;
    public static final int MAX_NEAR = 200;

    /** {@code Resources/RscRiverList.aspx} (1.60.0): every type/letter/monitor/fish/page combination is its own key. */
    public static final int MAX_BROWSE_PAGES = 4000;
    public static final int MAX_BROWSE_LETTERS = 2000;
    public static final int MAX_STATES = 50;

    private final WaterListQueryRepository delegate;
    private final TtlLru<JsonNode> browse;
    private final TtlLru<JsonNode> browseLetters;
    private final TtlLru<JsonNode> states;
    private final TtlLru<JsonNode> letters;
    private final TtlLru<JsonNode> pages;
    private final TtlLru<JsonNode> searches;
    private final TtlLru<JsonNode> near;
    private final TtlLru<JsonNode> lastEdited;

    public CachingWaterListQueryRepository(WaterListQueryRepository delegate) {
        this(delegate, Clock.systemUTC());
    }

    CachingWaterListQueryRepository(WaterListQueryRepository delegate, Clock clock) {
        this.delegate = delegate;
        this.letters = new TtlLru<>(MAX_LETTERS, TTL_MILLIS, clock);
        this.pages = new TtlLru<>(MAX_PAGES, TTL_MILLIS, clock);
        this.searches = new TtlLru<>(MAX_SEARCHES, TTL_MILLIS, clock);
        this.near = new TtlLru<>(MAX_NEAR, TTL_MILLIS, clock);
        this.lastEdited = new TtlLru<>(1, LAST_EDITED_TTL_MILLIS, clock);
        this.browse = new TtlLru<>(MAX_BROWSE_PAGES, TTL_MILLIS, clock);
        this.browseLetters = new TtlLru<>(MAX_BROWSE_LETTERS, TTL_MILLIS, clock);
        this.states = new TtlLru<>(MAX_STATES, TTL_MILLIS, clock);
    }

    @Override
    public JsonNode browse(String country, String state, int locType, String letter, boolean monitor, boolean fish,
                           int page) {
        String key = country + "|" + state + "|" + locType + "|" + letter + "|" + flag(monitor) + flag(fish) + "|" + page;
        return browse.get(key, () -> delegate.browse(country, state, locType, letter, monitor, fish, page));
    }

    @Override
    public JsonNode browseLetters(String country, String state, int locType, boolean monitor, boolean fish) {
        String key = country + "|" + state + "|" + locType + "|" + flag(monitor) + flag(fish);
        return browseLetters.get(key, () -> delegate.browseLetters(country, state, locType, monitor, fish));
    }

    @Override
    public JsonNode states(String country) {
        return states.get(country, () -> delegate.states(country));
    }

    private static char flag(boolean b) {
        return b ? '1' : '0';
    }

    @Override
    public JsonNode letters(String country, String state, int locType) {
        return letters.get(country + "|" + state + "|" + locType, () -> delegate.letters(country, state, locType));
    }

    @Override
    public JsonNode page(String country, String state, int locType, String letter, int page) {
        String key = country + "|" + state + "|" + locType + "|" + letter + "|" + page;
        return pages.get(key, () -> delegate.page(country, state, locType, letter, page));
    }

    /** The term is matched case-insensitively by SQL Server, and nothing echoes it back, so the key is case-folded. */
    @Override
    public JsonNode search(String query) {
        return searches.get(query.toLowerCase(Locale.ROOT), () -> delegate.search(query));
    }

    @Override
    public JsonNode near(double lat, double lon, double radiusKm) {
        return near.get(lat + "|" + lon + "|" + radiusKm, () -> delegate.near(lat, lon, radiusKm));
    }

    @Override
    public JsonNode lastEdited() {
        return lastEdited.get("last", delegate::lastEdited);
    }
}

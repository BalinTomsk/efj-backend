package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Fills the water-list cache at startup (1.58.2), so nobody waits for a cold list after docapi restarts: the first US
 * page reads SQL Server for ~17 s, close to cproxy's 10 s read timeout. For each default view of
 * {@code Editor/WindshieldListCA.aspx} (CA/ON and US/NY, lakes) it loads the A-Z bar, page 1 of "A" (what the page shows
 * first) and then page 1 of every other letter in the bar. One query at a time, on one background thread, so SQL Server
 * never sees a burst; a failure is logged and the next key is tried (that key is simply loaded on first use).
 */
public final class WaterListWarmup {

    private static final Logger log = LoggerFactory.getLogger(WaterListWarmup.class);

    /** A default view: country, state and water-body type (1 = lake). */
    public record View(String country, String state, int locType) {
    }

    /** The two views the page opens with ({@code ?Country=CA} -> ON, {@code ?Country=US} -> NY). */
    public static final List<View> DEFAULT_VIEWS = List.of(new View("CA", "ON", 1), new View("US", "NY", 1));

    private WaterListWarmup() {
    }

    /**
     * Loads every key of {@code views} through {@code cache}.
     *
     * @return how many documents were loaded without an error
     */
    public static int warm(WaterListQueryRepository cache, List<View> views) {
        long start = System.currentTimeMillis();
        int ok = 0;
        int failed = 0;
        for (View v : views) {
            Set<String> letters = new LinkedHashSet<>();
            letters.add("A");
            try {
                JsonNode bar = cache.letters(v.country(), v.state(), v.locType());
                ok++;
                if (bar != null && bar.path("letters").isArray()) {
                    for (JsonNode l : bar.path("letters")) {
                        String s = l.asText("");
                        if (!s.isEmpty()) {
                            letters.add(s.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
                        }
                    }
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("water-list warm-up: letters {}/{}/{} failed: {}", v.country(), v.state(), v.locType(),
                        e.toString());
            }
            for (String letter : letters) {
                try {
                    cache.page(v.country(), v.state(), v.locType(), letter, 1);
                    ok++;
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("water-list warm-up: page {}/{}/{}/{} failed: {}", v.country(), v.state(), v.locType(),
                            letter, e.toString());
                }
            }
        }
        log.info("water-list warm-up: {} documents loaded, {} failed, {} ms", ok, failed,
                System.currentTimeMillis() - start);
        return ok;
    }
}

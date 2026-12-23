package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.util.Optional;

/**
 * Caching decorator for {@link HomeRepository} (1.61.0): every answer, a miss included, is held {@link #TTL_MILLIS},
 * so the home page costs SQL Server one read per lake, species and the catch card per 5 minutes however many
 * visitors it has. A failure is not stored ({@link TtlLru} never stores a supplier's exception). Copies are handed
 * out, so a caller cannot change a cached card.
 */
public class CachingHomeRepository implements HomeRepository {

    /** 5 minutes. */
    public static final long TTL_MILLIS = 5 * 60 * 1000L;

    public static final int MAX_ENTRIES = 2000;

    private final HomeRepository delegate;
    private final TtlLru<Optional<String>> lakes;
    private final TtlLru<Optional<ObjectNode>> fish;
    private final TtlLru<Optional<ObjectNode>> latest;

    public CachingHomeRepository(HomeRepository delegate) {
        this(delegate, Clock.systemUTC());
    }

    CachingHomeRepository(HomeRepository delegate, Clock clock) {
        this.delegate = delegate;
        this.lakes = new TtlLru<>(MAX_ENTRIES, TTL_MILLIS, clock);
        this.fish = new TtlLru<>(MAX_ENTRIES, TTL_MILLIS, clock);
        this.latest = new TtlLru<>(1, TTL_MILLIS, clock);
    }

    @Override
    public Optional<String> lakeName(String lakeId) {
        return lakes.get(lakeId, () -> delegate.lakeName(lakeId));
    }

    @Override
    public Optional<ObjectNode> fish(String fishId) {
        return fish.get(fishId, () -> delegate.fish(fishId)).map(ObjectNode::deepCopy);
    }

    @Override
    public Optional<ObjectNode> latestCatch() {
        return latest.get("latest", delegate::latestCatch).map(ObjectNode::deepCopy);
    }
}

package com.fishfind.docapi.repo;

import java.time.Clock;

/**
 * Caching decorator for {@link IpBlockRepository} (1.59.0): each (ip, mode) answer is held {@link #TTL_MILLIS}, so a
 * visitor's page views cost one SQL call per 5 minutes at most, and a newly banned address is refused within 5
 * minutes. A failure is not stored ({@link TtlLru} never stores a supplier's exception).
 */
public class CachingIpBlockRepository implements IpBlockRepository {

    /** 5 minutes. */
    public static final long TTL_MILLIS = 5 * 60 * 1000L;

    public static final int MAX_ENTRIES = 5000;

    private final IpBlockRepository delegate;
    private final TtlLru<Boolean> cache;

    public CachingIpBlockRepository(IpBlockRepository delegate) {
        this(delegate, Clock.systemUTC());
    }

    CachingIpBlockRepository(IpBlockRepository delegate, Clock clock) {
        this.delegate = delegate;
        this.cache = new TtlLru<>(MAX_ENTRIES, TTL_MILLIS, clock);
    }

    @Override
    public boolean blocked(String ip, boolean cloud) {
        Boolean v = cache.get((cloud ? "c|" : "b|") + ip, () -> delegate.blocked(ip, cloud));
        return Boolean.TRUE.equals(v);
    }
}

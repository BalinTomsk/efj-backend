package com.fishfind.docapi.repo;

import java.util.LinkedHashMap;
import java.util.Map;

/** Push devices in memory (default, no-database profile): every account exists, at most 10 devices each. */
public class InMemoryPushDeviceRepository implements PushDeviceRepository {

    private static final int MAX_DEVICES = 10;

    /** token → account, the one registered longest ago first */
    private final Map<String, String> owners = new LinkedHashMap<>();

    @Override
    public synchronized int set(String userId, String token) {
        String owner = userId.toLowerCase();
        owners.remove(token);
        owners.put(token, owner);
        if (owners.values().stream().filter(owner::equals).count() > MAX_DEVICES) {
            owners.entrySet().stream().filter(e -> e.getValue().equals(owner)).map(Map.Entry::getKey).findFirst()
                    .ifPresent(owners::remove);
        }
        return REGISTERED;
    }

    @Override
    public synchronized void remove(String userId, String token) {
        owners.remove(token, userId.toLowerCase());
    }

    synchronized String owner(String token) {
        return owners.get(token);
    }
}

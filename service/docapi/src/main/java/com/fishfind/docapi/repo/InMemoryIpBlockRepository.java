package com.fishfind.docapi.repo;

/** Without a database nothing is blocked (the in-memory profile). */
public class InMemoryIpBlockRepository implements IpBlockRepository {

    @Override
    public boolean blocked(String ip, boolean cloud) {
        return false;
    }
}

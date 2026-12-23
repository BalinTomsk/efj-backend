package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Optional;

/** Without a database the home page has no names, no hover cards and no catch card (the in-memory profile). */
public class InMemoryHomeRepository implements HomeRepository {

    @Override
    public Optional<String> lakeName(String lakeId) {
        return Optional.empty();
    }

    @Override
    public Optional<ObjectNode> fish(String fishId) {
        return Optional.empty();
    }

    @Override
    public Optional<ObjectNode> latestCatch() {
        return Optional.empty();
    }
}

package com.fishfind.docapi.repo;

/** Deletion requests and reports in the default, no-database profile: accepted and not kept. */
public class InMemoryAccountSafetyRepository implements AccountSafetyRepository {

    @Override
    public int requestDeletion(String userId) {
        return DELETION_QUEUED;
    }

    @Override
    public int report(int kind, String targetId, String userId, String reason, boolean author) {
        return REPORT_QUEUED;
    }
}

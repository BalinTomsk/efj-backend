package com.fishfind.docapi.repo;

/**
 * Account deletion requests and content reports (envfish-droid P4-04) on {@code dbo.account_deletion} and
 * {@code dbo.content_report}. Both procedures answer a repeated call with the same result, so both may be retried.
 * Completing a deletion and deciding a report are the admin's, on the website; docapi has no route for them.
 */
public interface AccountSafetyRepository {

    /** {@code sp_account_deletion_request} results. */
    int DELETION_QUEUED = 1;
    int ADMIN_ACCOUNT = -2;
    int NO_ACCOUNT = -3;

    /** {@code sp_content_report_add} kinds. */
    int KIND_COMMENT = 1;
    int KIND_CATCH = 2;

    /** {@code sp_content_report_add} results. */
    int REPORT_QUEUED = 1;
    int TOO_MANY_TODAY = -1;
    int INVALID = -2;
    int NO_ITEM = -3;
    int OWN_ITEM = -4;

    /** Disables account {@code userId} and queues it for deletion; one of the deletion result constants. */
    int requestDeletion(String userId);

    /**
     * Queues {@code userId}'s report of item {@code targetId}, or with {@code author} of the angler who wrote it; one of
     * the report result constants.
     */
    int report(int kind, String targetId, String userId, String reason, boolean author);
}

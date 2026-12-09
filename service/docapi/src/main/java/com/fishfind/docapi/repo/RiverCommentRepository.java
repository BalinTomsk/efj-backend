package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Comments on a water body (1.57.0, envfish-droid P4-02) on {@code dbo.lake_comment}: any signed-in account reads and
 * posts, its author or an admin deletes (soft).
 */
public interface RiverCommentRepository {

    /** {@code sp_lake_comment_add} results. */
    int ADDED = 1;
    int TOO_MANY_TODAY = -1;
    int INVALID_TEXT = -2;
    int NO_WATER_BODY = -3;

    /** {@code sp_lake_comment_delete} results. */
    int DELETED = 1;
    int NOT_FOUND = 0;
    int NOT_YOURS = -1;

    /** A post's result code and, when {@link #ADDED}, the new comment's id. */
    record Added(int result, String commentId) {}

    /**
     * {@code {guid, lakeName, total, comments:[{commentId, author, mine, created, text}]}}, newest first
     * ({@code dbo.fn_lake_comment_list_json}); {@code null} when {@code lakeId} is not a water body.
     */
    JsonNode list(String lakeId, String viewerId, int limit);

    /** Posts {@code text} as {@code userId} on {@code lakeId}. */
    Added add(String lakeId, String userId, String text);

    /** Soft-deletes comment {@code commentId} of {@code lakeId}; one of the delete result constants. */
    int delete(String lakeId, String commentId, String userId, boolean admin);
}

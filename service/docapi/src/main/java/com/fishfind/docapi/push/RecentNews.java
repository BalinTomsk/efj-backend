package com.fishfind.docapi.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fishfind.docapi.repo.CsNewsClient;
import com.fishfind.docapi.repo.CsNewsUnavailableException;

import java.util.ArrayList;
import java.util.List;

/**
 * The stories of the last days from csnews-env ({@code GET /api/v1/csnews/recent}). Always the whole window: a draft
 * published late keeps its first created time and appears behind newer stories, so no position is kept between sweeps.
 */
public class RecentNews {

    /** The same window as {@code sp_push_delivery_claim}. */
    static final int DAYS = 3;
    static final int PAGE = 500;
    static final int MAX_PAGES = 20;

    private final CsNewsClient csnews;

    public RecentNews(CsNewsClient csnews) {
        this.csnews = csnews;
    }

    public List<PushStory> read() {
        List<PushStory> stories = new ArrayList<>();
        String before = "";
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode data = csnews.get("/recent?days=" + DAYS + "&limit=" + PAGE + before);
            if (data == null || !data.path("items").isArray()) {
                throw new CsNewsUnavailableException("csnews-env has no /recent (it needs 0.7.0)", null);
            }
            data.get("items").forEach(item -> stories.add(csnews.bind(item, PushStory.class, "recent story")));
            JsonNode next = data.get("nextBefore");
            if (next == null || next.isNull()) {
                break;
            }
            before = "&before=" + next.asLong();
        }
        return stories;
    }
}

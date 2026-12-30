package com.fishfind.docapi.push;

import java.util.List;

/**
 * A recent story, as csnews-env's {@code GET /recent} answers it.
 *
 * @param created when the story was created, UTC ISO-8601 (not the article's own date)
 * @param lakeId  the water body it names, or null
 * @param fishIds the species it names, 0..3
 */
public record PushStory(String newsId, String title, String source, String created, String lakeId, List<String> fishIds) {
}

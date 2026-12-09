package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Water-body comments in memory (default, no-database profile): any water body exists, no names, no daily cap. */
public class InMemoryRiverCommentRepository implements RiverCommentRepository {

    private static final class Comment {
        final String id;
        final String lake;
        final String user;
        final String text;
        final Instant created;
        volatile boolean deleted;

        Comment(String id, String lake, String user, String text, Instant created) {
            this.id = id;
            this.lake = lake;
            this.user = user;
            this.text = text;
            this.created = created;
        }
    }

    private final List<Comment> comments = new CopyOnWriteArrayList<>();

    @Override
    public JsonNode list(String lakeId, String viewerId, int limit) {
        String lake = lakeId.toLowerCase(Locale.ROOT);
        List<Comment> live = comments.stream().filter(c -> c.lake.equals(lake) && !c.deleted)
                .sorted((a, b) -> b.created.compareTo(a.created)).toList();
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.put("guid", lake);
        out.putNull("lakeName");
        out.put("total", live.size());
        ArrayNode list = out.putArray("comments");
        live.stream().limit(limit).forEach(c -> list.addObject()
                .put("commentId", c.id)
                .putNull("author")
                .put("mine", c.user.equalsIgnoreCase(viewerId == null ? "" : viewerId))
                .put("created", c.created.truncatedTo(ChronoUnit.SECONDS).toString())
                .put("text", c.text));
        return out;
    }

    @Override
    public Added add(String lakeId, String userId, String text) {
        String t = text == null ? "" : text.strip();
        if (t.isEmpty() || t.length() > 2000) {
            return new Added(INVALID_TEXT, null);
        }
        String id = UUID.randomUUID().toString();
        comments.add(new Comment(id, lakeId.toLowerCase(Locale.ROOT), userId, t, Instant.now()));
        return new Added(ADDED, id);
    }

    @Override
    public int delete(String lakeId, String commentId, String userId, boolean admin) {
        for (Comment c : comments) {
            if (c.id.equalsIgnoreCase(commentId) && c.lake.equalsIgnoreCase(lakeId) && !c.deleted) {
                if (!admin && !c.user.equalsIgnoreCase(userId)) {
                    return NOT_YOURS;
                }
                c.deleted = true;
                return DELETED;
            }
        }
        return NOT_FOUND;
    }
}

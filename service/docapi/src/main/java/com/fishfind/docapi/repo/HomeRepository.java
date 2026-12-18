package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Optional;

/**
 * What the website's home page ({@code Default.aspx}) used to read from SQL Server itself on every view (1.61.0), so
 * the page needs no SQL Server connection: the name of a water body a lead article mentions, the hover card of a
 * species it tags, and the "Latest Catch" card. The news itself is {@code /news/featured} and {@code /news/more}.
 */
public interface HomeRepository {

    /** {@code SELECT TOP 1 lake_name FROM dbo.SearchLakeList(@lake) ORDER BY irank}, as the page's LookupLakeName. */
    Optional<String> lakeName(String lakeId);

    /**
     * One species' hover card from {@code dbo.fn_edit_fish_general(@fish_id)}:
     * {@code {fish_id, fish_name, fish_latin, fish_description, fish_image_id, fish_image_gender, fish_image_juvenile}}.
     */
    Optional<ObjectNode> fish(String fishId);

    /**
     * {@code dbo.fn_default_latest_catch_json()} with {@code catch_memo_photo_pic} holding the card's picture
     * (base64): the photo row's bytes ({@code dbo.fn_catch_memo_photo_handler}) when the memo has a photo id, else the
     * bytes the function itself embeds. Empty when there is no such catch.
     */
    Optional<ObjectNode> latestCatch();
}

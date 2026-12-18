package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The water list of the website's {@code Editor/WindshieldListCA.aspx} (1.58.0): the A-Z bar, one grid page, the
 * search box, the "near" box and the admin "last lake" link, so that page reads nothing from SQL Server itself.
 * Arguments arrive validated and normalized by {@code WaterListController}. Every document is
 * {@code {"items":[...]}} (never null for a list) except {@link #letters} and {@link #lastEdited}.
 */
public interface WaterListQueryRepository {

    /**
     * {@code dbo.fn_water_list_letters_json}: distinct first letters of the unfished, unmonitored water bodies of one
     * type in a state, sorted.
     *
     * @return {@code {"letters":["A","B",...]}}
     */
    JsonNode letters(String country, String state, int locType);

    /**
     * {@code dbo.fn_water_list_json}: one 25-row page of {@code dbo.fn_river_list(state, country, locType, letter, 0,
     * 0, page)}.
     *
     * @param letter one character: a letter, a digit, {@code #} or {@code $} (every letter); empty matches only the
     *               digit rows, as the SQL function does
     */
    JsonNode page(String country, String state, int locType, String letter, int page);

    /** {@code dbo.fn_water_list_search_json}: {@code dbo.SearchLakeList(query)}, best rank first. */
    JsonNode search(String query);

    /** {@code dbo.fn_water_list_near_json}: water bodies within {@code radiusKm} of the point, nearest first. */
    JsonNode near(double lat, double lon, double radiusKm);

    /**
     * {@code dbo.fn_lake_last_edited_json}: the water body edited last.
     *
     * @return {@code {"lake_id":"..."}}, or {@code null} when there is no water body
     */
    JsonNode lastEdited();
}

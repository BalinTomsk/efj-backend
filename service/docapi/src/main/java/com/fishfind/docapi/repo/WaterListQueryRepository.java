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

    /**
     * 1.60.0, the grid of the website's {@code Resources/RscRiverList.aspx}: one 25-row page of
     * {@code dbo.fn_river_list(state, country, locType, letter, monitor, fish, page)} with the columns that page shows.
     *
     * @return {@code {"items":[...]}}, empty past the last row; every item carries {@code itg}, the total row count
     */
    JsonNode browse(String country, String state, int locType, String letter, boolean monitor, boolean fish, int page);

    /**
     * 1.60.0, the A-Z bar of {@code Resources/RscRiverList.aspx}: the distinct non-null symbols of
     * {@code dbo.fn_river_sym(state, country, locType, '$', monitor, fish)}, sorted.
     *
     * @return {@code {"letters":["A","B",...]}}
     */
    JsonNode browseLetters(String country, String state, int locType, boolean monitor, boolean fish);

    /**
     * 1.60.0, the state drop-down of {@code Resources/RscRiverList.aspx}: {@code dbo.fn_resource_state(country)} in the
     * order SQL Server returns it (the page never sorted it).
     *
     * @return {@code {"states":["ON","QC",...]}}
     */
    JsonNode states(String country);
}

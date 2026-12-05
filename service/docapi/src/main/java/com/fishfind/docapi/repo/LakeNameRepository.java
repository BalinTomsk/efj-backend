package com.fishfind.docapi.repo;

import java.util.Collection;
import java.util.Map;

/**
 * Names and types of water bodies from SQL Server, for the map layers that come from the envmap service (1.47.0):
 * its database has no lake table.
 */
public interface LakeNameRepository {

    /** One water body; {@code lakeId} is the upper-case GUID, as SQL Server renders it. */
    record LakeName(String lakeId, String lakeName, Integer locType) {}

    /**
     * @param lakeIds GUIDs in any case; an empty collection costs no query
     * @return the water bodies that exist, keyed by upper-case GUID; unknown ids are absent
     */
    Map<String, LakeName> byIds(Collection<String> lakeIds);
}

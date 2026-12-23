package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The map layers of the river viewer, the attachments of the lake "Maps" editor (1.46.0) and the documents of a water
 * body (1.49.0) the regulation-zone shapes (1.54.0) and the administrative-area (map-zone) shapes (1.55.0), all from the envmap service. Ids are canonical lower-case GUIDs and positive attachment / document ids,
 * checked by {@code EnvMapController}.
 */
public interface EnvMapRepository {

    /** The water body's contours (GeoJSON FeatureCollection; empty {@code features} when none). */
    JsonNode lakeShapes(String lakeId, Integer detail);

    /** The depth contours of a water body (GeoJSON FeatureCollection, shallowest first; empty {@code features} when none). */
    JsonNode lakeDepth(String lakeId, Integer detail, Integer limit);

    /** The contours crossing a box, simplified for {@code zoom}. */
    JsonNode shapes(double west, double south, double east, double north, int zoom, Integer limit);

    /** {@code {lakeId, waterfalls:[…], dams:[…]}}. */
    JsonNode lakeBarriers(String lakeId);

    /** Dams and waterfalls inside a box as GeoJSON points. */
    JsonNode barriers(double west, double south, double east, double north, Integer limit);

    /** The attachments of a water body, oldest first, without bytes. */
    JsonNode maps(String lakeId);

    /** One attachment, or {@code null} when it is not one of this water body. */
    JsonNode map(String lakeId, int mapId);

    /** The bytes of one attachment, or {@code null} (unknown id, or a link entry). */
    EnvMapClient.FileReply mapFile(String lakeId, int mapId);

    /** Adds a file or link: {@code {lakeId, id, status: created|existing}}. */
    JsonNode createMap(String lakeId, JsonNode body);

    /** Replaces the fields: {@code {lakeId, id, status: updated}}, or {@code null} when unknown. */
    JsonNode updateMap(String lakeId, int mapId, JsonNode body);

    /** {@code {lakeId, id, status: deleted}}, or {@code null} when unknown. */
    JsonNode deleteMap(String lakeId, int mapId);

    /** The documents of a water body (PDF, Word, OpenDocument, RTF, text), oldest first, without bytes. */
    JsonNode documents(String lakeId);

    /** One document, or {@code null} when it is not one of this water body. */
    JsonNode document(String lakeId, int documentId);

    /** The bytes of one document, or {@code null} when unknown. */
    EnvMapClient.FileReply documentFile(String lakeId, int documentId);

    /** Adds a document: {@code {lakeId, id, status: created|existing}}. */
    JsonNode createDocument(String lakeId, JsonNode body);

    /** {@code {lakeId, id, status: deleted}}, or {@code null} when unknown. */
    JsonNode deleteDocument(String lakeId, int documentId);

    /** The regulation zones of a country / state (null = all), without shapes (1.54.0). */
    JsonNode regulationZones(String country, String state);

    /** Every zone whose shape contains the point (zones may overlap), narrowed by country / state when given. */
    JsonNode regulationZonesAt(double lon, double lat, String country, String state);

    /** One regulation zone as a GeoJSON Feature with its shape, or {@code null} when unknown. */
    JsonNode regulationZone(int zoneId);

    /** Adds a zone: {@code {id, status: created}}; a duplicate is {@link EnvMapConflictException}. */
    JsonNode createRegulationZone(JsonNode body);

    /** Changes the given fields: {@code {id, status: updated}}, or {@code null} when unknown. */
    JsonNode updateRegulationZone(int zoneId, JsonNode body);

    /** {@code {id, status: deleted}}, or {@code null} when unknown. */
    JsonNode deleteRegulationZone(int zoneId);

    /** Administrative areas (country / state / county / municipality), every filter optional (null), no shapes (1.55.0). */
    JsonNode mapZones(String country, String state, String level, String county, String query, Integer limit);

    /** Every administrative area whose shape contains the point, country down to municipality. */
    JsonNode mapZonesAt(double lon, double lat, String country, String level);

    /** One administrative area as a GeoJSON Feature with its shape, or {@code null} when unknown. */
    JsonNode mapZone(int zoneId);

    /** Adds an area: {@code {id, status: created}}; a duplicate is {@link EnvMapConflictException}. */
    JsonNode createMapZone(JsonNode body);

    /** Changes the given fields: {@code {id, status: updated}}, or {@code null} when unknown. */
    JsonNode updateMapZone(int zoneId, JsonNode body);

    /** {@code {id, status: deleted}}, or {@code null} when unknown. */
    JsonNode deleteMapZone(int zoneId);
}

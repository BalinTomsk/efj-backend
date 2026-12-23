package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Locale;

/** {@link EnvMapRepository} over {@link EnvMapClient}: one envmap route per method, same path and query names. */
public class HttpEnvMapRepository implements EnvMapRepository {

    private final EnvMapClient client;

    public HttpEnvMapRepository(EnvMapClient client) {
        this.client = client;
    }

    private static String lake(String lakeId) {
        return "/lake/" + EnvMapClient.enc(lakeId);
    }

    private static String box(double west, double south, double east, double north) {
        return String.format(Locale.ROOT, "west=%s&south=%s&east=%s&north=%s", west, south, east, north);
    }

    @Override
    public JsonNode lakeShapes(String lakeId, Integer detail) {
        return client.get(lake(lakeId) + "/shapes" + (detail == null ? "" : "?detail=" + detail));
    }

    @Override
    public JsonNode lakeDepth(String lakeId, Integer detail, Integer limit) {
        String query = (detail == null ? "" : "&detail=" + detail) + (limit == null ? "" : "&limit=" + limit);
        return client.get(lake(lakeId) + "/depth" + (query.isEmpty() ? "" : "?" + query.substring(1)));
    }

    @Override
    public JsonNode shapes(double west, double south, double east, double north, int zoom, Integer limit) {
        return client.get("/shapes?" + box(west, south, east, north) + "&zoom=" + zoom
                + (limit == null ? "" : "&limit=" + limit));
    }

    @Override
    public JsonNode lakeBarriers(String lakeId) {
        return client.get(lake(lakeId) + "/barriers");
    }

    @Override
    public JsonNode barriers(double west, double south, double east, double north, Integer limit) {
        return client.get("/barriers?" + box(west, south, east, north) + (limit == null ? "" : "&limit=" + limit));
    }

    @Override
    public JsonNode maps(String lakeId) {
        return client.get(lake(lakeId) + "/maps");
    }

    @Override
    public JsonNode map(String lakeId, int mapId) {
        return client.get(lake(lakeId) + "/maps/" + mapId);
    }

    @Override
    public EnvMapClient.FileReply mapFile(String lakeId, int mapId) {
        return client.getFile(lake(lakeId) + "/maps/" + mapId + "/file");
    }

    @Override
    public JsonNode createMap(String lakeId, JsonNode body) {
        return client.send("POST", lake(lakeId) + "/maps", body);
    }

    @Override
    public JsonNode updateMap(String lakeId, int mapId, JsonNode body) {
        return client.send("PUT", lake(lakeId) + "/maps/" + mapId, body);
    }

    @Override
    public JsonNode deleteMap(String lakeId, int mapId) {
        return client.send("DELETE", lake(lakeId) + "/maps/" + mapId, null);
    }

    @Override
    public JsonNode documents(String lakeId) {
        return client.get(lake(lakeId) + "/documents");
    }

    @Override
    public JsonNode document(String lakeId, int documentId) {
        return client.get(lake(lakeId) + "/documents/" + documentId);
    }

    @Override
    public EnvMapClient.FileReply documentFile(String lakeId, int documentId) {
        return client.getFile(lake(lakeId) + "/documents/" + documentId + "/file");
    }

    @Override
    public JsonNode createDocument(String lakeId, JsonNode body) {
        return client.send("POST", lake(lakeId) + "/documents", body);
    }

    @Override
    public JsonNode deleteDocument(String lakeId, int documentId) {
        return client.send("DELETE", lake(lakeId) + "/documents/" + documentId, null);
    }

    @Override
    public JsonNode regulationZones(String country, String state) {
        StringBuilder query = new StringBuilder();
        if (country != null) {
            query.append("?country=").append(EnvMapClient.enc(country));
            if (state != null) {
                query.append("&state=").append(EnvMapClient.enc(state));
            }
        }
        return client.get("/zones" + query);
    }

    @Override
    public JsonNode regulationZonesAt(double lon, double lat, String country, String state) {
        StringBuilder query = new StringBuilder(String.format(Locale.ROOT, "?lon=%s&lat=%s", lon, lat));
        if (country != null) {
            query.append("&country=").append(EnvMapClient.enc(country));
            if (state != null) {
                query.append("&state=").append(EnvMapClient.enc(state));
            }
        }
        return client.get("/zones/at" + query);
    }

    @Override
    public JsonNode regulationZone(int zoneId) {
        return client.get("/zones/" + zoneId);
    }

    @Override
    public JsonNode createRegulationZone(JsonNode body) {
        return client.send("POST", "/zones", body);
    }

    @Override
    public JsonNode updateRegulationZone(int zoneId, JsonNode body) {
        return client.send("PATCH", "/zones/" + zoneId, body);
    }

    @Override
    public JsonNode deleteRegulationZone(int zoneId) {
        return client.send("DELETE", "/zones/" + zoneId, null);
    }

    @Override
    public JsonNode mapZones(String country, String state, String level, String county, String query, Integer limit) {
        StringBuilder q = new StringBuilder();
        param(q, "country", country);
        param(q, "state", state);
        param(q, "level", level);
        param(q, "county", county);
        param(q, "q", query);
        param(q, "limit", limit == null ? null : limit.toString());
        return client.get("/map-zones" + q);
    }

    @Override
    public JsonNode mapZonesAt(double lon, double lat, String country, String level) {
        StringBuilder q = new StringBuilder(String.format(Locale.ROOT, "?lon=%s&lat=%s", lon, lat));
        param(q, "country", country);
        param(q, "level", level);
        return client.get("/map-zones/at" + q);
    }

    @Override
    public JsonNode mapZone(int zoneId) {
        return client.get("/map-zones/" + zoneId);
    }

    @Override
    public JsonNode createMapZone(JsonNode body) {
        return client.send("POST", "/map-zones", body);
    }

    @Override
    public JsonNode updateMapZone(int zoneId, JsonNode body) {
        return client.send("PATCH", "/map-zones/" + zoneId, body);
    }

    @Override
    public JsonNode deleteMapZone(int zoneId) {
        return client.send("DELETE", "/map-zones/" + zoneId, null);
    }

    private static void param(StringBuilder query, String name, String value) {
        if (value != null) {
            query.append(query.isEmpty() ? '?' : '&').append(name).append('=').append(EnvMapClient.enc(value));
        }
    }
}

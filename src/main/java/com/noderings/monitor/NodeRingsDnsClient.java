package com.noderings.monitor;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Lightweight async client for the NodeRings Free GeoDNS API (https://api.noderings.com).
 */
public final class NodeRingsDnsClient {

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 20;

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String apiToken;
    private final String organizationId;
    private final String userAgent;
    private final Gson gson = new Gson();

    public record DnsRecord(String name, String type, int ttl, List<String> rdata) {}

    public static final class NodeRingsApiException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final int statusCode;

        public NodeRingsApiException(String message, int statusCode) {
            super(message);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }

    public NodeRingsDnsClient(HttpClient httpClient, String apiToken, String organizationId, String userAgent) {
        this(httpClient, PluginConfig.DEFAULT_API_BASE_URL, apiToken, organizationId, userAgent);
    }

    NodeRingsDnsClient(HttpClient httpClient, String baseUrl, String apiToken, String organizationId, String userAgent) {
        this.httpClient = httpClient;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiToken = apiToken == null ? "" : apiToken.trim();
        this.organizationId = organizationId == null ? "" : organizationId.trim();
        this.userAgent = userAgent;
    }

    public CompletableFuture<String> resolveZoneId(String zoneName) {
        String target = normalizeZone(zoneName);
        if (target.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("DNS zone name must not be blank."));
        }
        return findZonePage(target, 1);
    }

    private CompletableFuture<String> findZonePage(String targetZone, int page) {
        if (page > MAX_PAGES) {
            return CompletableFuture.failedFuture(
                    new NodeRingsApiException("DNS zone '" + targetZone + "' not found in NodeRings account.", 404)
            );
        }
        URI uri = URI.create(baseUrl + "/v1/dns/zones?page=" + page + "&pageSize=" + PAGE_SIZE);
        HttpRequest request = requestBuilder(uri).GET().build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenCompose(response -> {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        return CompletableFuture.failedFuture(toApiException(response));
                    }
                    JsonObject root = parseJsonObject(response.body());
                    JsonArray zones = root.has("zones") && root.get("zones").isJsonArray()
                            ? root.getAsJsonArray("zones")
                            : new JsonArray();

                    for (JsonElement element : zones) {
                        if (!element.isJsonObject()) {
                            continue;
                        }
                        JsonObject zone = element.getAsJsonObject();
                        String name = zone.has("name") && !zone.get("name").isJsonNull()
                                ? normalizeZone(zone.get("name").getAsString())
                                : "";
                        String id = zone.has("id") && !zone.get("id").isJsonNull()
                                ? zone.get("id").getAsString().trim()
                                : "";
                        if (targetZone.equals(name) && !id.isEmpty()) {
                            return CompletableFuture.completedFuture(id);
                        }
                    }

                    int totalCount = root.has("totalCount") && root.get("totalCount").isJsonPrimitive()
                            ? root.get("totalCount").getAsInt()
                            : 0;
                    boolean hasMore = zones.size() >= PAGE_SIZE && (totalCount == 0 || page * PAGE_SIZE < totalCount);
                    if (hasMore) {
                        return findZonePage(targetZone, page + 1);
                    }
                    return CompletableFuture.failedFuture(
                            new NodeRingsApiException("DNS zone '" + targetZone + "' not found in NodeRings account.", 404)
                    );
                });
    }

    public CompletableFuture<Void> upsertRecord(String zoneId, DnsRecord record) {
        String encodedZoneId = URLEncoder.encode(zoneId, StandardCharsets.UTF_8).replace("+", "%20");
        URI uri = URI.create(baseUrl + "/v1/dns/zones/" + encodedZoneId + "/records");

        JsonObject recordObj = new JsonObject();
        recordObj.addProperty("name", record.name());
        recordObj.addProperty("type", record.type());
        recordObj.addProperty("ttl", record.ttl());
        JsonArray rdataArr = new JsonArray();
        for (String value : record.rdata()) {
            rdataArr.add(value);
        }
        recordObj.add("rdata", rdataArr);

        JsonObject payload = new JsonObject();
        payload.add("record", recordObj);

        HttpRequest request = requestBuilder(uri)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(gson.toJson(payload), StandardCharsets.UTF_8))
                .build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenCompose(response -> {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        return CompletableFuture.failedFuture(toApiException(response));
                    }
                    return CompletableFuture.completedFuture(null);
                });
    }

    private HttpRequest.Builder requestBuilder(URI uri) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .header("User-Agent", userAgent);
        if (!apiToken.isEmpty()) {
            builder.header("Authorization", "Bearer " + apiToken);
        }
        if (!organizationId.isEmpty()) {
            builder.header("X-Organization-ID", organizationId);
        }
        return builder;
    }

    private static NodeRingsApiException toApiException(HttpResponse<String> response) {
        String message = "NodeRings API returned HTTP " + response.statusCode();
        try {
            JsonObject obj = parseJsonObject(response.body());
            if (obj.has("message") && !obj.get("message").isJsonNull()) {
                message = obj.get("message").getAsString();
            } else if (obj.has("error") && !obj.get("error").isJsonNull()) {
                message = obj.get("error").getAsString();
            }
        } catch (RuntimeException ignored) {
            // keep default HTTP status message
        }
        if (response.statusCode() == 401 || response.statusCode() == 403) {
            message = "Authentication failed (" + response.statusCode() + "): " + message;
        }
        return new NodeRingsApiException(message, response.statusCode());
    }

    private static JsonObject parseJsonObject(String body) {
        if (body == null || body.isBlank()) {
            return new JsonObject();
        }
        JsonElement el = JsonParser.parseString(body);
        return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
    }

    private static String normalizeZone(String zone) {
        if (zone == null) {
            return "";
        }
        String s = zone.trim().toLowerCase(Locale.ROOT);
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}

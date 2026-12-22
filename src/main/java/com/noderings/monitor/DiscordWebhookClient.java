package com.noderings.monitor;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

/**
 * Sends lightweight server start/stop and periodic status embeds to a Discord webhook.
 */
public final class DiscordWebhookClient {

    public enum EventKind {
        STARTED(0x22C55E, "Server Online"),
        STOPPED(0xEF4444, "Server Stopping"),
        STATUS(0x3B82F6, "Server Status");

        final int color;
        final String label;

        EventKind(int color, String label) {
            this.color = color;
            this.label = label;
        }
    }

    public record ServerSnapshot(
            String serverName,
            String version,
            int onlinePlayers,
            int maxPlayers,
            String displayHost,
            int port,
            String bannerStyle
    ) {}

    private final HttpClient httpClient;
    private final PluginConfig.DiscordConfig config;
    private final String userAgent;
    private final Gson gson = new Gson();

    public DiscordWebhookClient(HttpClient httpClient, PluginConfig.DiscordConfig config, String userAgent) {
        this.httpClient = httpClient;
        this.config = config;
        this.userAgent = userAgent;
    }

    public JsonObject buildPayload(EventKind kind, ServerSnapshot snapshot) {
        String title = (snapshot.serverName() != null && !snapshot.serverName().isBlank())
                ? snapshot.serverName() + " — " + kind.label
                : "Minecraft " + kind.label;

        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("color", kind.color);
        embed.addProperty("timestamp", Instant.now().toString());

        JsonArray fields = new JsonArray();
        fields.add(field("Players", snapshot.onlinePlayers() + " / " + snapshot.maxPlayers(), true));
        fields.add(field("Version", snapshot.version(), true));

        if (snapshot.displayHost() != null && !snapshot.displayHost().isBlank()) {
            String addr = snapshot.port() == PluginConfig.DEFAULT_MINECRAFT_PORT
                    ? snapshot.displayHost()
                    : snapshot.displayHost() + ":" + snapshot.port();
            fields.add(field("Address", "`" + addr + "`", true));

            String statusUrl = BannerSnippetBuilder.statusPageUrl(snapshot.displayHost(), snapshot.port());
            embed.addProperty("url", statusUrl);

            if (config.includeBannerImage() && kind != EventKind.STOPPED) {
                JsonObject image = new JsonObject();
                image.addProperty("url", BannerSnippetBuilder.badgeUrl(
                        snapshot.displayHost(), snapshot.port(), "png", snapshot.bannerStyle()
                ));
                embed.add("image", image);
            }
        }

        embed.add("fields", fields);

        JsonObject footer = new JsonObject();
        footer.addProperty("text", "NodeRings Monitor • noderings.com");
        embed.add("footer", footer);

        JsonArray embeds = new JsonArray();
        embeds.add(embed);

        JsonObject payload = new JsonObject();
        payload.add("embeds", embeds);
        return payload;
    }

    public CompletableFuture<Boolean> send(EventKind kind, ServerSnapshot snapshot) {
        if (!config.isConfigured()) {
            return CompletableFuture.completedFuture(false);
        }
        JsonObject payload = buildPayload(kind, snapshot);
        HttpRequest request = HttpRequest.newBuilder(URI.create(config.webhookUrl()))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("User-Agent", userAgent)
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(payload), StandardCharsets.UTF_8))
                .build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .thenApply(resp -> resp.statusCode() >= 200 && resp.statusCode() < 300)
                .exceptionally(err -> false);
    }

    private static JsonObject field(String name, String value, boolean inline) {
        JsonObject obj = new JsonObject();
        obj.addProperty("name", name);
        obj.addProperty("value", value);
        obj.addProperty("inline", inline);
        return obj;
    }
}

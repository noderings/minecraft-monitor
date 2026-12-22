package com.noderings.monitor;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DiscordWebhookClientTest {

    private HttpServer server;
    private String webhookUrl;
    private final AtomicReference<String> receivedBody = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        webhookUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/webhook";
        server.createContext("/webhook", exchange -> {
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void postsEmbedWithBannerImageOnStart() {
        PluginConfig.DiscordConfig cfg = new PluginConfig.DiscordConfig(true, webhookUrl, true, true, 0, true, "SMP");
        DiscordWebhookClient client = new DiscordWebhookClient(HttpClient.newHttpClient(), cfg, "test-agent");

        DiscordWebhookClient.ServerSnapshot snap = new DiscordWebhookClient.ServerSnapshot(
                "SMP", "1.21.4", 12, 50, "play.example.com", 25565, "banner"
        );
        Boolean ok = client.send(DiscordWebhookClient.EventKind.STARTED, snap).join();
        assertTrue(ok);

        JsonObject payload = JsonParser.parseString(receivedBody.get()).getAsJsonObject();
        JsonObject embed = payload.getAsJsonArray("embeds").get(0).getAsJsonObject();
        assertEquals("SMP — Server Online", embed.get("title").getAsString());
        assertEquals(
                "https://noderings.com/api/game-badge/minecraft/play.example.com.png?style=banner",
                embed.getAsJsonObject("image").get("url").getAsString()
        );
    }
}

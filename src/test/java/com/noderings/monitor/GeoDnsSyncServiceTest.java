package com.noderings.monitor;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GeoDnsSyncServiceTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> currentIp = new AtomicReference<>("203.0.113.10");
    private final List<JsonObject> putPayloads = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        server.createContext("/ip", exchange -> {
            byte[] bytes = (currentIp.get() + "\n").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        server.createContext("/v1/dns/zones", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                respondJson(exchange, 200, "{\"zones\":[{\"id\":\"z-1\",\"name\":\"example.com\"}],\"totalCount\":1}");
            } else if ("PUT".equals(exchange.getRequestMethod())) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                putPayloads.add(JsonParser.parseString(body).getAsJsonObject());
                respondJson(exchange, 200, "{}");
            }
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void upsertsAAndSrvOnChangeAndSkipsWhenUnchanged() {
        HttpClient http = HttpClient.newHttpClient();
        PublicIpDetector ipDetector = new PublicIpDetector(http, List.of(baseUrl + "/ip"), "test-agent");
        NodeRingsDnsClient dnsClient = new NodeRingsDnsClient(http, baseUrl, "tok", "", "test-agent");

        PluginConfig.SrvConfig srv = new PluginConfig.SrvConfig(true, "", 0, 5, 0, "");
        PluginConfig.GeoDnsConfig geo = new PluginConfig.GeoDnsConfig(true, "tok", "", "example.com", "play", 300, 300, srv);
        GeoDnsSyncService service = new GeoDnsSyncService(geo, ipDetector, dnsClient);

        GeoDnsSyncService.SyncResult first = service.sync(false, 25575).join();
        assertEquals(GeoDnsSyncService.SyncOutcome.UPDATED, first.outcome());
        assertEquals("203.0.113.10", first.detectedIp());
        assertEquals(2, putPayloads.size());
        assertEquals("A", putPayloads.get(0).getAsJsonObject("record").get("type").getAsString());
        assertEquals("SRV", putPayloads.get(1).getAsJsonObject("record").get("type").getAsString());
        assertEquals("0 5 25575 play.example.com.",
                putPayloads.get(1).getAsJsonObject("record").getAsJsonArray("rdata").get(0).getAsString());

        GeoDnsSyncService.SyncResult second = service.sync(false, 25575).join();
        assertEquals(GeoDnsSyncService.SyncOutcome.UNCHANGED, second.outcome());
        assertEquals(2, putPayloads.size());

        currentIp.set("198.51.100.88");
        GeoDnsSyncService.SyncResult third = service.sync(false, 25575).join();
        assertEquals(GeoDnsSyncService.SyncOutcome.UPDATED, third.outcome());
        assertEquals("198.51.100.88", third.detectedIp());
        assertEquals(4, putPayloads.size());
    }

    private static void respondJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}

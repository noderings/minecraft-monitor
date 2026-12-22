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
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class NodeRingsDnsClientTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private final AtomicReference<String> lastOrg = new AtomicReference<>();
    private final AtomicReference<String> lastPutBody = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void resolvesZoneAndUpsertsRecordWithExpectedHeadersAndBody() {
        server.createContext("/v1/dns/zones", exchange -> {
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastOrg.set(exchange.getRequestHeaders().getFirst("X-Organization-ID"));

            if ("GET".equals(exchange.getRequestMethod())) {
                String json = "{\"zones\":[{\"id\":\"zone-123\",\"name\":\"example.com\"}],\"totalCount\":1}";
                respond(exchange, 200, json);
            } else if ("PUT".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getPath().equals("/v1/dns/zones/zone-123/records")) {
                byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
                lastPutBody.set(new String(bodyBytes, StandardCharsets.UTF_8));
                respond(exchange, 200, "{\"name\":\"play\",\"type\":\"A\",\"ttl\":300,\"rdata\":[\"203.0.113.7\"]}");
            } else {
                respond(exchange, 404, "{\"message\":\"not found\"}");
            }
        });

        NodeRingsDnsClient client = new NodeRingsDnsClient(HttpClient.newHttpClient(), baseUrl, "secret-token", "org-42", "test-agent");
        String zoneId = client.resolveZoneId("example.com").join();
        assertEquals("zone-123", zoneId);
        assertEquals("Bearer secret-token", lastAuth.get());
        assertEquals("org-42", lastOrg.get());

        client.upsertRecord(zoneId, new NodeRingsDnsClient.DnsRecord("play", "A", 300, List.of("203.0.113.7"))).join();

        JsonObject sent = JsonParser.parseString(lastPutBody.get()).getAsJsonObject();
        assertTrue(sent.has("record"));
        JsonObject rec = sent.getAsJsonObject("record");
        assertEquals("play", rec.get("name").getAsString());
        assertEquals("A", rec.get("type").getAsString());
        assertEquals(300, rec.get("ttl").getAsInt());
        assertEquals("203.0.113.7", rec.getAsJsonArray("rdata").get(0).getAsString());
    }

    @Test
    void reportsAuthErrorsCleanly() {
        server.createContext("/v1/dns/zones", exchange ->
                respond(exchange, 401, "{\"message\":\"invalid token\"}")
        );

        NodeRingsDnsClient client = new NodeRingsDnsClient(HttpClient.newHttpClient(), baseUrl, "bad-token", "", "test-agent");
        CompletionException ex = assertThrows(CompletionException.class, () -> client.resolveZoneId("example.com").join());
        assertInstanceOf(NodeRingsDnsClient.NodeRingsApiException.class, ex.getCause());
        NodeRingsDnsClient.NodeRingsApiException apiEx = (NodeRingsDnsClient.NodeRingsApiException) ex.getCause();
        assertEquals(401, apiEx.statusCode());
        assertTrue(apiEx.getMessage().contains("invalid token"));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}

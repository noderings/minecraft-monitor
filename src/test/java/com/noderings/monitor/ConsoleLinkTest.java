package com.noderings.monitor;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleLinkTest {

    private static final UUID JOE = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID ANN = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    @TempDir
    Path dir;
    private HttpServer server;
    private volatile int code = 200;
    private volatile String errorBody = "";
    private volatile String bans = "{\"v\":1,\"bans\":[{\"player\":\"" + JOE + "\",\"reason\":\"Banned: grief\"}]}";
    private final List<String> posted = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/public/game-plugin/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean isBans = exchange.getRequestURI().getPath().endsWith("/bans");
            int answer = "tok".equals(exchange.getRequestHeaders().getFirst("X-NodeRings-Token")) ? code : 404;
            String etag = "\"" + bans.hashCode() + "\"";
            if (answer == 200 && isBans && etag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                answer = 304;
            }
            if (answer == 200 && !isBans) {
                posted.add(body);
            }
            exchange.getResponseHeaders().set("ETag", etag);
            String text = answer == 200 && isBans ? bans : answer >= 400 ? errorBody : "";
            byte[] out = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer, out.length == 0 ? -1 : out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ConsoleLink link(String token) {
        return new ConsoleLink(HttpClient.newHttpClient(), "http://127.0.0.1:" + server.getAddress().getPort(),
                token, "test", dir.resolve("bans.json"), warnings::add);
    }

    @Test
    void sendsEventsOnceAndInOrder() {
        ConsoleLink link = link("tok");
        for (int i = 0; i < ConsoleEvents.MAX_BATCH + 1; i++) {
            link.events().add("chat", JOE, "Joe", "m" + i);
        }
        link.flush();
        assertEquals(2, posted.size());
        assertEquals(0, link.events().size());
        JsonArray second = JsonParser.parseString(posted.get(1)).getAsJsonObject().getAsJsonArray("events");
        assertEquals(1, second.size());
        assertEquals("m" + ConsoleEvents.MAX_BATCH, second.get(0).getAsJsonObject().get("text").getAsString());
        assertEquals(ConsoleLink.State.CONNECTED, link.state());
    }

    @Test
    void keepsEventsAndBansWhileUnreachable() {
        ConsoleLink link = link("tok");
        assertTrue(link.syncBans());
        assertFalse(link.syncBans(), "unchanged");
        code = 503;
        link.events().add("chat", JOE, "Joe", "hi");
        link.flush();
        assertEquals(1, link.events().size());
        assertEquals(ConsoleLink.State.UNREACHABLE, link.state());
        assertEquals(0, warnings.size(), "one failure is no news");

        ConsoleLink restarted = link("tok");
        restarted.loadCachedBans();
        assertNotNull(restarted.bans().match(JOE, "Joe", 0));
        ConsoleLink other = link("other");
        other.loadCachedBans();
        assertEquals(0, other.bans().size(), "another server's copy is not used");
    }

    @Test
    void oneRefusalKeepsTheBans() {
        ConsoleLink link = link("tok");
        assertTrue(link.syncBans());
        code = 404;
        link.syncBans();
        assertEquals(ConsoleLink.State.TOKEN_REFUSED, link.state());
        assertEquals(1, link.bans().size());
    }

    @Test
    void anotherKindOf404IsNoRefusal() {
        ConsoleLink link = link("tok");
        assertTrue(link.syncBans());
        code = 404;
        errorBody = "{\"message\":\"Not Found\"}";
        link.syncBans();
        assertEquals(ConsoleLink.State.UNREACHABLE, link.state());
        assertEquals(1, link.bans().size());
    }

    @Test
    void dropsTheOldestEventsWhenFull() {
        ConsoleEvents events = new ConsoleEvents();
        for (int i = 0; i < ConsoleEvents.MAX_WAITING + 10; i++) {
            events.add("chat", JOE, "Joe", "m" + i);
        }
        assertEquals(ConsoleEvents.MAX_WAITING, events.size());
        assertTrue(events.next().body().contains("\"m10\""));
    }

    @Test
    void matchesBansByUuidAndName() {
        BanList list = BanList.parse("{\"bans\":[{\"player\":\"069A79F444E94726A5BEFCA90E38AAF5\",\"reason\":\"a\",\"until\":1000},"
                + "{\"player\":\"ann\",\"reason\":\"b\"},{\"player\":\"Ann\",\"reason\":\"c\",\"until\":5}]}");
        assertEquals("a", list.match(JOE, "Renamed", 999).reason());
        assertNull(list.match(JOE, "Renamed", 1000), "ended");
        assertEquals("b", list.match(ANN, "ANN", 1000).reason(), "the permanent ban wins");
        assertNull(list.match(ANN, "Bob", 0));
        assertThrows(RuntimeException.class, () -> BanList.parse("<html>"));
        assertThrows(RuntimeException.class, () -> BanList.parse("{}"));
    }

    @Test
    void privateCommandsNeverLeave() {
        for (String c : List.of("/login a", "/LOGIN a", "/authme:register a a", "/msg Ann hi", "/minecraft:tell Ann hi",
                "noderings link nrl_x", "/nr link nrl_x", "//login a")) {
            assertTrue(CommandFilter.isPrivate(c), c);
        }
        for (String c : List.of("/home", "/logout", "say hi", "/tp Ann", "/")) {
            assertFalse(CommandFilter.isPrivate(c), c);
        }
    }
}

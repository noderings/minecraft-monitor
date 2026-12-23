package com.noderings.monitor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LoginGuardTest {

    @TempDir
    Path dir;

    @Test
    void reportsARefusalOncePerMinute() throws Exception {
        Path cache = dir.resolve("bans.json");
        // SHA-256 of the token "t", as ConsoleLink writes it.
        Files.writeString(cache, "e3b98a4da31a127d4bde6e43033f66ba\n{\"bans\":[{\"player\":\"Joe\",\"reason\":\"Banned\"}]}");
        ConsoleLink link = new ConsoleLink(HttpClient.newHttpClient(), "http://127.0.0.1:1", "t", "test", cache, w -> { });
        link.loadCachedBans();
        LoginGuard guard = new LoginGuard(link);
        UUID joe = UUID.randomUUID();
        assertNotNull(guard.check(joe, "joe"));
        assertNotNull(guard.check(joe, "joe"));
        assertNull(guard.check(UUID.randomUUID(), "Ann"));
        assertEquals(1, link.events().size());
    }
}

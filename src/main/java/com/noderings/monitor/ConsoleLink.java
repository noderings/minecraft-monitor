package com.noderings.monitor;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Consumer;

/**
 * The link to the server's NodeRings page: sends events and keeps a copy of its bans.
 * Both methods block, so call them from an async task only.
 */
public final class ConsoleLink {

    static final String TOKEN_HEADER = "X-NodeRings-Token";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final long MAX_BACKOFF_MS = 60_000;
    /** One stray 404 must not lift every ban, so the token has to be refused this often in a row. */
    static final int REFUSALS_TO_UNLINK = 3;
    static final int FAILURES_TO_WARN = 3;

    public enum State { WAITING, CONNECTED, UNREACHABLE, TOKEN_REFUSED }

    private final HttpClient http;
    private final String baseUrl;
    private final String token;
    private final String userAgent;
    private final Path cacheFile;
    private final Consumer<String> warn;
    private final ConsoleEvents events = new ConsoleEvents();

    private volatile BanList bans = BanList.EMPTY;
    private volatile State state = State.WAITING;
    private String etag = "";
    private int refusals;
    private int failures;
    private long retryAt;

    public ConsoleLink(HttpClient http, String baseUrl, String token, String userAgent, Path cacheFile, Consumer<String> warn) {
        this.http = http;
        this.baseUrl = baseUrl;
        this.token = token;
        this.userAgent = userAgent;
        this.cacheFile = cacheFile;
        this.warn = warn;
    }

    public ConsoleEvents events() {
        return events;
    }

    public BanList bans() {
        return bans;
    }

    public State state() {
        return state;
    }

    /** Loads the bans of the last run, so they hold even when the server starts while NodeRings is unreachable. */
    public void loadCachedBans() {
        try {
            String[] parts = Files.readString(cacheFile).split("\n", 2);
            if (parts.length == 2 && parts[0].equals(tokenHash())) {
                bans = BanList.parse(parts[1]);
            }
        } catch (IOException | RuntimeException ignored) {
            // No copy yet, or a damaged one: the first sync brings the bans.
        }
    }

    /** What the status command says when there is no link. */
    public static final String NOT_LINKED = "Not linked (get a token on your server's NodeRings page)";

    /** The link in one line, for the status command. */
    public String summary() {
        int count = bans.size();
        String copy = count + (count == 1 ? " ban" : " bans");
        return switch (state) {
            case CONNECTED -> "Connected, " + copy;
            case WAITING -> "Connecting, " + copy + " from the last run";
            case UNREACHABLE -> "NodeRings cannot be reached, " + copy + " still enforced, events waiting: " + events.size();
            case TOKEN_REFUSED -> "The token is not valid any more";
        };
    }

    /** Sends the waiting events before a shutdown, but never holds it up for longer than limit. */
    public void flush(Duration limit) {
        Thread last = Thread.ofVirtual().start(this::flush);
        try {
            last.join(limit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Sends the waiting events. */
    public synchronized void flush() {
        while (System.currentTimeMillis() >= retryAt) {
            ConsoleEvents.Batch batch = events.next();
            if (batch == null) {
                return;
            }
            HttpResponse<String> answer = send(request("events")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(batch.body())));
            if (answer == null) {
                return;
            }
            int code = answer.statusCode();
            if (code == 400 || code == 413) {
                warn.accept("NodeRings did not take a batch of events (HTTP " + code + "); is this plugin up to date?");
            }
            events.sent(batch);
        }
    }

    /** Reads the bans. Returns true when they changed. */
    public synchronized boolean syncBans() {
        if (System.currentTimeMillis() < retryAt) {
            return false;
        }
        HttpRequest.Builder request = request("bans").GET();
        if (!etag.isEmpty()) {
            request.header("If-None-Match", etag);
        }
        HttpResponse<String> answer = send(request);
        if (answer == null || answer.statusCode() != 200) {
            return false;
        }
        try {
            bans = BanList.parse(answer.body());
        } catch (RuntimeException e) {
            warn.accept("Could not read the NodeRings bans: " + e.getMessage());
            return false;
        }
        etag = answer.headers().firstValue("ETag").orElse("");
        saveCache(answer.body());
        return true;
    }

    private HttpRequest.Builder request(String route) {
        return HttpRequest.newBuilder(URI.create(baseUrl + "/v1/public/game-plugin/" + route))
                .timeout(TIMEOUT)
                .header(TOKEN_HEADER, token)
                .header("User-Agent", userAgent);
    }

    /** Returns the answer, or null when the request has to be made again later. */
    private HttpResponse<String> send(HttpRequest.Builder request) {
        int code;
        HttpResponse<String> answer;
        try {
            answer = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            code = answer.statusCode();
        } catch (IOException e) {
            failed(State.UNREACHABLE, "NodeRings cannot be reached (" + e.getClass().getSimpleName() + "); trying again.");
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        // A refused token is a 404 without a body. Any other 404 comes from something in between
        // or a missing route, and must not lift the bans.
        if (code == 404 && answer.body().isEmpty()) {
            if (++refusals >= REFUSALS_TO_UNLINK) {
                bans = BanList.EMPTY;
                etag = "";
                deleteCache();
            }
            failed(State.TOKEN_REFUSED, "NodeRings does not know this token. Get a new one on your server's page and run /noderings link <token>.");
            return null;
        }
        refusals = 0;
        if (code == 429 || code >= 500 || code == 401 || code == 403 || code == 404) {
            failed(State.UNREACHABLE, "NodeRings answered HTTP " + code + "; trying again.");
            return null;
        }
        failures = 0;
        retryAt = 0;
        state = State.CONNECTED;
        return answer;
    }

    private void failed(State next, String message) {
        // A single failed request is normal on the internet: say so only when it goes on.
        if (++failures == FAILURES_TO_WARN) {
            warn.accept(message);
        }
        state = next;
        retryAt = System.currentTimeMillis() + Math.min(MAX_BACKOFF_MS, 1000L << Math.min(failures, 6));
    }

    private void saveCache(String body) {
        try {
            Files.createDirectories(cacheFile.getParent());
            Path tmp = cacheFile.resolveSibling(cacheFile.getFileName() + ".tmp");
            Files.writeString(tmp, tokenHash() + "\n" + body);
            Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            warn.accept("Could not save the bans to " + cacheFile.getFileName() + ": " + e.getMessage());
        }
    }

    private void deleteCache() {
        try {
            Files.deleteIfExists(cacheFile);
        } catch (IOException e) {
            warn.accept("Could not delete " + cacheFile.getFileName() + ": " + e.getMessage());
        }
    }

    private String tokenHash() {
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(sum, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

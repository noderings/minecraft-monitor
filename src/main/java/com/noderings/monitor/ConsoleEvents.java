package com.noderings.monitor;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.UUID;

/**
 * Events waiting to be sent. Bounded: when NodeRings cannot be reached for long, the oldest are dropped.
 */
public final class ConsoleEvents {

    static final int MAX_WAITING = 5000;
    static final int MAX_BATCH = 500;
    static final int MAX_TEXT = 1000;

    /** @param lastSeq the last event in the body, for {@link #sent} */
    public record Batch(String body, long lastSeq) {}

    private record Waiting(long seq, JsonObject json) {}

    private final String run = UUID.randomUUID().toString().replace("-", "");
    private final ArrayDeque<Waiting> waiting = new ArrayDeque<>();
    private long seq;

    public void add(String type, UUID id, String name, String text) {
        add(event(type, id, name, text));
    }

    public static JsonObject event(String type, UUID id, String name, String text) {
        JsonObject e = new JsonObject();
        e.addProperty("type", type);
        if (id != null) {
            e.addProperty("id", id.toString());
            e.addProperty("name", name);
        }
        if (text != null && !text.isBlank()) {
            e.addProperty("text", text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text);
        }
        return e;
    }

    public synchronized void add(JsonObject event) {
        event.addProperty("seq", ++seq);
        event.addProperty("at", System.currentTimeMillis());
        waiting.addLast(new Waiting(seq, event));
        if (waiting.size() > MAX_WAITING) {
            waiting.removeFirst();
        }
    }

    /** The oldest waiting events, or null when there are none. They wait on until {@link #sent}. */
    public synchronized Batch next() {
        if (waiting.isEmpty()) {
            return null;
        }
        JsonArray events = new JsonArray();
        long last = 0;
        for (Waiting w : waiting) {
            if (events.size() == MAX_BATCH) {
                break;
            }
            events.add(w.json());
            last = w.seq();
        }
        JsonObject body = new JsonObject();
        body.addProperty("v", 1);
        body.addProperty("run", run);
        body.addProperty("sent_at", System.currentTimeMillis());
        body.add("events", events);
        return new Batch(body.toString(), last);
    }

    public synchronized void sent(Batch batch) {
        while (!waiting.isEmpty() && waiting.peekFirst().seq() <= batch.lastSeq()) {
            waiting.removeFirst();
        }
    }

    public synchronized int size() {
        return waiting.size();
    }
}

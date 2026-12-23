package com.noderings.monitor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * An immutable copy of the server's NodeRings bans, matched by UUID or player name.
 */
public final class BanList {

    public static final BanList EMPTY = new BanList(Map.of());

    /** @param until end in epoch milliseconds, 0 for a permanent ban */
    public record Ban(String reason, long until) {
        boolean activeAt(long now) {
            return until == 0 || until > now;
        }
    }

    private final Map<String, Ban> bans;

    private BanList(Map<String, Ban> bans) {
        this.bans = bans;
    }

    /** Reads the answer of the bans route; throws a RuntimeException when it is not one. */
    public static BanList parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray list = root.getAsJsonArray("bans");
        if (list == null) {
            throw new IllegalArgumentException("no bans in the answer");
        }
        Map<String, Ban> out = new HashMap<>();
        for (JsonElement element : list) {
            JsonObject ban = element.getAsJsonObject();
            String reason = ban.has("reason") ? ban.get("reason").getAsString() : "Banned";
            long until = ban.has("until") ? ban.get("until").getAsLong() : 0;
            // Two lists can ban the same player: the longer ban counts.
            out.merge(key(ban.get("player").getAsString()), new Ban(reason, until), BanList::longer);
        }
        return new BanList(Map.copyOf(out));
    }

    private static Ban longer(Ban a, Ban b) {
        if (a.until() == 0) {
            return a;
        }
        return b.until() == 0 || b.until() > a.until() ? b : a;
    }

    private static String key(String player) {
        return player.strip().replace("-", "").toLowerCase(Locale.ROOT);
    }

    /** The active ban of a player, or null. */
    public Ban match(UUID id, String name, long now) {
        Ban ban = bans.get(key(id.toString()));
        if (ban != null && ban.activeAt(now)) {
            return ban;
        }
        ban = bans.get(key(name));
        return ban != null && ban.activeAt(now) ? ban : null;
    }

    public int size() {
        return bans.size();
    }
}

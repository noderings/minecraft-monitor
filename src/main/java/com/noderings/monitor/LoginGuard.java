package com.noderings.monitor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Checks logins against the NodeRings bans and reports refusals, at most one per player and minute. */
public final class LoginGuard {

    private static final long REFUSED_REPEAT_MS = 60_000;

    private final ConsoleLink link;
    private final Map<UUID, Long> refused = new ConcurrentHashMap<>();

    public LoginGuard(ConsoleLink link) {
        this.link = link;
    }

    /** The ban that keeps the player out, or null. */
    public BanList.Ban check(UUID id, String name) {
        long now = System.currentTimeMillis();
        BanList.Ban ban = link.bans().match(id, name, now);
        if (ban == null) {
            return null;
        }
        refused.values().removeIf(at -> now - at > REFUSED_REPEAT_MS);
        if (refused.putIfAbsent(id, now) == null) {
            link.events().add("refused", id, name, ban.reason());
        }
        return ban;
    }
}

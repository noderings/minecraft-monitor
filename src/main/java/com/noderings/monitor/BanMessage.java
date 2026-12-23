package com.noderings.monitor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** What a banned player reads. */
public final class BanMessage {

    private static final DateTimeFormatter UNTIL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private BanMessage() {}

    public static Component of(BanList.Ban ban) {
        Component message = Component.text(ban.reason(), NamedTextColor.RED);
        if (ban.until() == 0) {
            return message;
        }
        return message.appendNewline()
                .append(Component.text("Until " + UNTIL.format(Instant.ofEpochMilli(ban.until())), NamedTextColor.GRAY));
    }
}

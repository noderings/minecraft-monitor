package com.noderings.monitor.velocity;

import com.noderings.monitor.PluginConfig.ConsoleConfig;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** config.properties of the proxy. */
final class ProxyConfig {

    private static final String TEMPLATE = """
            # Links this proxy to its page on NodeRings: live chat, joins, server switches and commands there,
            # and your NodeRings bans enforced here before players reach any server. No open port is needed.
            # Get the token on your server's page (console tab), then run in the proxy console: noderings link <token>
            # Keep it secret. Player IP addresses, login commands and private messages are never sent.
            token=%s
            send-chat=%s
            send-commands=%s
            enforce-bans=%s
            """;

    private final Path file;

    ProxyConfig(Path dir) {
        this.file = dir.resolve("config.properties");
    }

    /** Reads the file; writes it with the defaults when there is none. */
    ConsoleConfig load() throws IOException {
        if (!Files.exists(file)) {
            ConsoleConfig defaults = new ConsoleConfig("", true, true, false, true);
            save(defaults);
            return defaults;
        }
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            p.load(in);
        } catch (IllegalArgumentException e) {
            throw new IOException("config.properties cannot be read: " + e.getMessage(), e);
        }
        return new ConsoleConfig(p.getProperty("token", ""), on(p, "send-chat"), on(p, "send-commands"), false, on(p, "enforce-bans"));
    }

    void save(ConsoleConfig c) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, TEMPLATE.formatted(c.token(), c.chat(), c.commands(), c.enforceBans()));
    }

    private static boolean on(Properties p, String key) {
        return !"false".equalsIgnoreCase(p.getProperty(key, "true").strip());
    }
}

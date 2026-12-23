package com.noderings.monitor.velocity;

import com.google.inject.Inject;
import com.noderings.monitor.BanList;
import com.noderings.monitor.BanMessage;
import com.noderings.monitor.ConsoleLink;
import com.noderings.monitor.PluginConfig;
import com.noderings.monitor.PluginConfig.ConsoleConfig;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The plugin on a Velocity proxy: the live console and the ban lists for a whole network.
 * velocity-plugin.json names this class; the same JAR runs on Paper through plugin.yml.
 */
public final class NodeRingsVelocityPlugin {

    private static final String API_BASE_URL = System.getProperty("noderings.api-url", PluginConfig.DEFAULT_API_BASE_URL);
    private static final String USAGE = "Usage: noderings <status|link <token>|unlink|reload>";

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dir;
    private final ProxyConfig file;
    private final String userAgent;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final List<ScheduledTask> tasks = new ArrayList<>();
    private ProxyListener listener;
    private volatile ConsoleLink link;

    @Inject
    public NodeRingsVelocityPlugin(ProxyServer proxy, Logger logger, @DataDirectory Path dir, PluginContainer self) {
        this.proxy = proxy;
        this.logger = logger;
        this.dir = dir;
        this.file = new ProxyConfig(dir);
        this.userAgent = "noderings-minecraft-monitor/" + self.getDescription().getVersion().orElse("dev") + " velocity";
    }

    @Subscribe
    public void onStart(ProxyInitializeEvent event) {
        proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder("noderings").plugin(this).build(), new Command());
        try {
            start(file.load());
        } catch (IOException e) {
            logger.error("NodeRings stays off: {}", e.getMessage());
        }
    }

    @Subscribe
    public void onStop(ProxyShutdownEvent event) {
        ConsoleLink last = link;
        stop();
        if (last != null) {
            last.flush(Duration.ofSeconds(3));
        }
    }

    private synchronized void start(ConsoleConfig config) {
        ConsoleLink old = link;
        stop();
        if (old != null) {
            proxy.getScheduler().buildTask(this, () -> old.flush()).schedule();
        }
        if (!config.isConfigured()) {
            if (!config.token().isEmpty()) {
                logger.warn("The token in config.properties is not a NodeRings server token; the live console stays off.");
            }
            return;
        }
        ConsoleLink next = new ConsoleLink(http, API_BASE_URL, config.token(), userAgent, dir.resolve("bans-cache.json"), logger::warn);
        next.loadCachedBans();
        listener = new ProxyListener(next, config, proxy.getAllPlayers());
        proxy.getEventManager().register(this, listener);
        link = next;
        tasks.add(proxy.getScheduler().buildTask(this, () -> next.flush()).repeat(Duration.ofSeconds(2)).schedule());
        // The ban sync also tells NodeRings that the network is up.
        tasks.add(proxy.getScheduler().buildTask(this, () -> {
            next.syncBans();
            if (config.enforceBans()) {
                kickBanned(next);
            }
        }).delay(Duration.ofSeconds(1)).repeat(Duration.ofSeconds(30)).schedule());
    }

    private synchronized void stop() {
        tasks.forEach(ScheduledTask::cancel);
        tasks.clear();
        if (listener != null) {
            proxy.getEventManager().unregisterListener(this, listener);
            listener = null;
        }
        link = null;
    }

    private void kickBanned(ConsoleLink from) {
        long now = System.currentTimeMillis();
        for (Player player : proxy.getAllPlayers()) {
            BanList.Ban ban = from.bans().match(player.getUniqueId(), player.getUsername(), now);
            if (ban != null) {
                player.disconnect(BanMessage.of(ban));
            }
        }
    }

    /** Console only: the token is a secret, and a player's /noderings belongs to the server they are on. */
    private final class Command implements SimpleCommand {

        @Override
        public boolean hasPermission(Invocation invocation) {
            return invocation.source() instanceof ConsoleCommandSource;
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            String start = invocation.arguments().length == 0 ? "" : invocation.arguments()[0];
            return invocation.arguments().length > 1 ? List.of()
                    : Stream.of("status", "link", "unlink", "reload").filter(s -> s.startsWith(start)).toList();
        }

        @Override
        public void execute(Invocation invocation) {
            String[] args = invocation.arguments();
            invocation.source().sendMessage(Component.text(answer(args.length == 0 ? "status" : args[0], args.length > 1 ? args[1] : "")));
        }

        private String answer(String action, String token) {
            try {
                switch (action) {
                    case "status" -> {
                        return "Live Console: " + (link == null ? ConsoleLink.NOT_LINKED : link.summary());
                    }
                    case "link" -> {
                        if (!ConsoleConfig.isToken(token)) {
                            return "Usage: noderings link <token> (from your server's NodeRings page)";
                        }
                        change(token);
                        return "[NodeRings] Token saved. Run \"noderings status\" in a few seconds to check the link.";
                    }
                    case "unlink" -> {
                        change("");
                        return "[NodeRings] Unlinked. Nothing is sent and NodeRings bans are not enforced.";
                    }
                    case "reload" -> {
                        start(file.load());
                        return "[NodeRings] Configuration reloaded.";
                    }
                    default -> {
                        return USAGE;
                    }
                }
            } catch (IOException e) {
                return "[NodeRings] That did not work: " + e.getMessage();
            }
        }

        private void change(String token) throws IOException {
            ConsoleConfig c = file.load();
            ConsoleConfig next = new ConsoleConfig(token, c.chat(), c.commands(), c.deaths(), c.enforceBans());
            file.save(next);
            start(next);
        }
    }
}

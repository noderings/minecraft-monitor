package com.noderings.monitor;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class NodeRingsMonitorPlugin extends JavaPlugin {

    /** Another API address, for tests of the plugin itself. */
    private static final String API_BASE_URL = System.getProperty("noderings.api-url", PluginConfig.DEFAULT_API_BASE_URL);

    private HttpClient httpClient;
    private volatile PluginConfig pluginConfig;
    private volatile GeoDnsSyncService geoDnsSyncService;
    private volatile DiscordWebhookClient discordWebhookClient;
    private volatile ConsoleLink consoleLink;
    private ConsoleListener consoleListener;
    private final List<ScheduledTask> scheduledTasks = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        loadServicesAndSchedule();

        PluginCommand cmd = getCommand("noderings");
        if (cmd != null) {
            NodeRingsCommand handler = new NodeRingsCommand(this);
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }

        int effectivePort = pluginConfig.effectivePort(Bukkit.getPort());
        geoDnsSyncService.sync(false, effectivePort).thenAccept(result -> {
            logSyncResult(result);
            String host = pluginConfig.resolveDisplayHost(result.detectedIp());
            if (host != null) {
                getLogger().info("NodeRings status page: " + BannerSnippetBuilder.statusPageUrl(host, effectivePort));
                getLogger().info("NodeRings status banner: "
                        + BannerSnippetBuilder.badgeUrl(host, effectivePort, "svg", pluginConfig.banner().style()));
            }
            if (pluginConfig.discord().isConfigured() && pluginConfig.discord().notifyOnStart()) {
                discordWebhookClient.send(DiscordWebhookClient.EventKind.STARTED, buildServerSnapshot());
            }
        });
    }

    @Override
    public void onDisable() {
        cancelScheduledTasks();
        ConsoleLink link = consoleLink;
        if (link != null) {
            // Send what is waiting, but never hold up the shutdown.
            Thread last = Thread.ofVirtual().start(link::flush);
            try {
                last.join(Duration.ofSeconds(3));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (pluginConfig != null && discordWebhookClient != null
                && pluginConfig.discord().isConfigured() && pluginConfig.discord().notifyOnStop()) {
            try {
                discordWebhookClient.send(DiscordWebhookClient.EventKind.STOPPED, buildServerSnapshot())
                        .get(3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // avoid delaying server shutdown
            }
        }
    }

    public synchronized void reloadPluginState() {
        reloadConfig();
        cancelScheduledTasks();
        loadServicesAndSchedule();
        int effectivePort = pluginConfig.effectivePort(Bukkit.getPort());
        geoDnsSyncService.sync(false, effectivePort).thenAccept(this::logSyncResult);
    }

    public PluginConfig pluginConfig() {
        return pluginConfig;
    }

    public GeoDnsSyncService geoDnsSyncService() {
        return geoDnsSyncService;
    }

    /** The link to the server's NodeRings page, or null when there is no token. */
    public ConsoleLink consoleLink() {
        return consoleLink;
    }

    /** Stores a new token (empty: unlink) and applies it. */
    public synchronized void link(String token) {
        getConfig().set("console.token", token);
        saveConfig();
        reloadPluginState();
    }

    private void startConsoleLink(PluginConfig cfg, String userAgent) {
        if (consoleListener != null) {
            HandlerList.unregisterAll(consoleListener);
            consoleListener = null;
        }
        ConsoleLink old = consoleLink;
        consoleLink = null;
        if (old != null) {
            Bukkit.getAsyncScheduler().runNow(this, task -> old.flush());
        }
        if (!cfg.console().isConfigured()) {
            if (!cfg.console().token().isEmpty()) {
                getLogger().warning("console.token is not a NodeRings server token; the live console stays off.");
            }
            return;
        }
        ConsoleLink link = new ConsoleLink(httpClient, API_BASE_URL, cfg.console().token(), userAgent,
                getDataFolder().toPath().resolve("bans-cache.json"), message -> getLogger().warning(message));
        link.loadCachedBans();
        consoleListener = new ConsoleListener(link, cfg.console());
        getServer().getPluginManager().registerEvents(consoleListener, this);
        consoleLink = link;
        scheduledTasks.add(Bukkit.getAsyncScheduler().runAtFixedRate(this, task -> link.flush(), 2, 2, TimeUnit.SECONDS));
        // The ban sync also tells NodeRings that the server is up.
        scheduledTasks.add(Bukkit.getAsyncScheduler().runAtFixedRate(this, task -> {
            link.syncBans();
            if (cfg.console().enforceBans()) {
                kickBanned(link);
            }
        }, 1, 30, TimeUnit.SECONDS));
    }

    private void kickBanned(ConsoleLink link) {
        long now = System.currentTimeMillis();
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) {
            BanList.Ban ban = link.bans().match(player.getUniqueId(), player.getName(), now);
            if (ban != null) {
                player.getScheduler().run(this, task -> player.kick(BanMessage.of(ban), PlayerKickEvent.Cause.BANNED), null);
            }
        }
    }

    private void loadServicesAndSchedule() {
        PluginConfig cfg = PluginConfig.fromFileConfiguration(getConfig());
        String userAgent = "noderings-minecraft-monitor/" + getPluginMeta().getVersion();

        PublicIpDetector ipDetector = new PublicIpDetector(httpClient, cfg.ipEndpoints(), userAgent);
        NodeRingsDnsClient dnsClient = new NodeRingsDnsClient(
                httpClient, cfg.geoDns().apiToken(), cfg.geoDns().organizationId(), userAgent
        );
        GeoDnsSyncService syncService = new GeoDnsSyncService(cfg.geoDns(), ipDetector, dnsClient);
        DiscordWebhookClient discordClient = new DiscordWebhookClient(httpClient, cfg.discord(), userAgent);

        this.pluginConfig = cfg;
        this.geoDnsSyncService = syncService;
        this.discordWebhookClient = discordClient;

        startConsoleLink(cfg, userAgent);

        int effectivePort = cfg.effectivePort(Bukkit.getPort());
        if (cfg.geoDns().isConfigured()) {
            long interval = cfg.geoDns().syncIntervalSeconds();
            scheduledTasks.add(Bukkit.getAsyncScheduler().runAtFixedRate(
                    this,
                    task -> syncService.sync(false, effectivePort).thenAccept(this::logSyncResult),
                    interval,
                    interval,
                    TimeUnit.SECONDS
            ));
        }

        if (cfg.discord().isConfigured() && cfg.discord().statusIntervalSeconds() > 0) {
            long interval = cfg.discord().statusIntervalSeconds();
            scheduledTasks.add(Bukkit.getAsyncScheduler().runAtFixedRate(
                    this,
                    task -> discordClient.send(DiscordWebhookClient.EventKind.STATUS, buildServerSnapshot()),
                    interval,
                    interval,
                    TimeUnit.SECONDS
            ));
        }
    }

    private void cancelScheduledTasks() {
        for (ScheduledTask task : scheduledTasks) {
            task.cancel();
        }
        scheduledTasks.clear();
    }

    private DiscordWebhookClient.ServerSnapshot buildServerSnapshot() {
        PluginConfig cfg = this.pluginConfig;
        int effectivePort = cfg.effectivePort(Bukkit.getPort());
        String displayHost = cfg.resolveDisplayHost(geoDnsSyncService.lastDetectedIp());
        String name = !cfg.discord().serverName().isEmpty()
                ? cfg.discord().serverName()
                : (displayHost != null ? displayHost : Bukkit.getName());
        return new DiscordWebhookClient.ServerSnapshot(
                name,
                Bukkit.getMinecraftVersion(),
                Bukkit.getOnlinePlayers().size(),
                Bukkit.getMaxPlayers(),
                displayHost,
                effectivePort,
                cfg.banner().style()
        );
    }

    private void logSyncResult(GeoDnsSyncService.SyncResult result) {
        switch (result.outcome()) {
            case UPDATED -> getLogger().info("[GeoDNS] " + result.message());
            case FAILED -> getLogger().warning("[GeoDNS] " + result.message());
            case UNCHANGED, DISABLED -> { /* quiet on routine ticks */ }
        }
    }
}

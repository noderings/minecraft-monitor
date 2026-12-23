package com.noderings.monitor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.sql.SQLException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class NodeRingsCommand implements CommandExecutor, TabCompleter {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z")
            .withZone(ZoneId.systemDefault());

    private final NodeRingsMonitorPlugin plugin;
    private final AtomicBoolean exporting = new AtomicBoolean();

    public NodeRingsCommand(NodeRingsMonitorPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("noderings.use")) {
            sender.sendMessage(Component.text("You do not have permission to use /noderings.", NamedTextColor.RED));
            return true;
        }

        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "status" -> handleStatus(sender);
            case "banner" -> handleBanner(sender, args.length >= 2 ? args[1] : null);
            case "sync" -> handleSync(sender);
            case "link" -> handleLink(sender, args.length >= 2 ? args[1] : "");
            case "unlink" -> handleUnlink(sender);
            case "export" -> handleExport(sender, args.length >= 2 ? args[1] : "");
            case "reload" -> handleReload(sender);
            default -> sendUsage(sender, label);
        }
        return true;
    }

    private void handleStatus(CommandSender sender) {
        PluginConfig cfg = plugin.pluginConfig();
        GeoDnsSyncService.SyncSnapshot snap = plugin.geoDnsSyncService().snapshot();
        int effectivePort = cfg.effectivePort(Bukkit.getPort());
        String displayHost = cfg.resolveDisplayHost(snap.lastDetectedIp());

        sender.sendMessage(header("NodeRings Monitor Status"));
        sender.sendMessage(kv("Server Version", Bukkit.getMinecraftVersion() + " (" + Bukkit.getName() + ")"));
        sender.sendMessage(kv("Players Online", Bukkit.getOnlinePlayers().size() + " / " + Bukkit.getMaxPlayers()));
        sender.sendMessage(kv("Public IPv4", snap.lastDetectedIp() != null ? snap.lastDetectedIp() : "Detecting..."));

        if (cfg.geoDns().enabled()) {
            String geoSummary = cfg.geoDns().isConfigured()
                    ? cfg.geoDns().fqdn() + " [" + snap.lastOutcome() + "]"
                    : "Enabled, missing api-token or zone";
            sender.sendMessage(kv("Free GeoDNS", geoSummary));
            if (snap.lastMessage() != null && !snap.lastMessage().isBlank()) {
                sender.sendMessage(kv("Last Sync", snap.lastMessage()
                        + (snap.lastSyncAt() != null ? " (" + TIME_FMT.format(snap.lastSyncAt()) + ")" : "")));
            }
        } else {
            sender.sendMessage(kv("Free GeoDNS", "Disabled (configure geodns in config.yml)"));
        }

        sender.sendMessage(kv("Live Console", consoleSummary()));

        if (displayHost != null) {
            String statusUrl = BannerSnippetBuilder.statusPageUrl(displayHost, effectivePort);
            Component link = Component.text(statusUrl, NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                    .clickEvent(ClickEvent.openUrl(statusUrl))
                    .hoverEvent(HoverEvent.showText(Component.text("Open NodeRings status page")));
            sender.sendMessage(Component.text("Status Page: ", NamedTextColor.GRAY).append(link));
        } else {
            sender.sendMessage(kv("Status Page", "Waiting for public IP detection (or set server.public-host)"));
        }
    }

    private void handleBanner(CommandSender sender, String requestedStyle) {
        PluginConfig cfg = plugin.pluginConfig();
        GeoDnsSyncService.SyncSnapshot snap = plugin.geoDnsSyncService().snapshot();
        int effectivePort = cfg.effectivePort(Bukkit.getPort());
        String displayHost = cfg.resolveDisplayHost(snap.lastDetectedIp());

        if (displayHost == null) {
            sender.sendMessage(Component.text(
                    "Public host/IP is not known yet. Set server.public-host in config.yml or run /noderings sync.",
                    NamedTextColor.YELLOW
            ));
            return;
        }

        String style = requestedStyle != null ? BannerSnippetBuilder.normalizeStyle(requestedStyle) : cfg.banner().style();
        BannerSnippetBuilder.Snippets snippets = BannerSnippetBuilder.build(
                displayHost, effectivePort, style, cfg.banner().widgetTheme()
        );

        sender.sendMessage(header("NodeRings Status Banner (" + snippets.style() + ")"));
        sendCopyable(sender, "Status Page", snippets.statusPageUrl());
        sendCopyable(sender, "SVG Banner", snippets.svgUrl());
        sendCopyable(sender, "PNG Banner", snippets.pngUrl());
        sendCopyable(sender, "Markdown", snippets.markdown());
        sendCopyable(sender, "HTML", snippets.html());
        sendCopyable(sender, "Iframe Widget", snippets.iframe());
        sender.sendMessage(Component.text(
                "Styles: " + String.join(", ", BannerSnippetBuilder.SUPPORTED_STYLES),
                NamedTextColor.DARK_GRAY
        ));
    }

    private void handleSync(CommandSender sender) {
        if (!sender.hasPermission("noderings.admin")) {
            sender.sendMessage(Component.text("You need noderings.admin permission to run /noderings sync.", NamedTextColor.RED));
            return;
        }
        sender.sendMessage(Component.text("Running public IP detection and NodeRings GeoDNS sync...", NamedTextColor.YELLOW));
        int effectivePort = plugin.pluginConfig().effectivePort(Bukkit.getPort());
        plugin.geoDnsSyncService().sync(true, effectivePort).thenAccept(result -> {
            NamedTextColor color = switch (result.outcome()) {
                case UPDATED, UNCHANGED -> NamedTextColor.GREEN;
                case DISABLED -> NamedTextColor.YELLOW;
                case FAILED -> NamedTextColor.RED;
            };
            String ipPart = result.detectedIp() != null ? " [IP: " + result.detectedIp() + "]" : "";
            sender.sendMessage(Component.text("[NodeRings] " + result.message() + ipPart, color));
        });
    }

    private String consoleSummary() {
        ConsoleLink link = plugin.consoleLink();
        if (link == null) {
            return "Not linked (get a token on your server's NodeRings page)";
        }
        int bans = link.bans().size();
        String copy = bans + (bans == 1 ? " ban" : " bans");
        return switch (link.state()) {
            case CONNECTED -> "Connected, " + copy;
            case WAITING -> "Connecting, " + copy + " from the last run";
            case UNREACHABLE -> "NodeRings cannot be reached, " + copy + " still enforced, events waiting: "
                    + link.events().size();
            case TOKEN_REFUSED -> "The token is not valid any more";
        };
    }

    private void handleLink(CommandSender sender, String token) {
        // Commands of players land in the server log, and the token is a secret.
        if (sender instanceof Player) {
            sender.sendMessage(Component.text("Run this in the server console: the token is a secret.", NamedTextColor.RED));
            return;
        }
        if (!sender.hasPermission("noderings.admin")) {
            sender.sendMessage(Component.text("You need noderings.admin permission to link the server.", NamedTextColor.RED));
            return;
        }
        if (!PluginConfig.ConsoleConfig.isToken(token)) {
            sender.sendMessage(Component.text("Usage: noderings link <token> (from your server's NodeRings page)", NamedTextColor.YELLOW));
            return;
        }
        plugin.link(token);
        sender.sendMessage(Component.text("[NodeRings] Token saved. Run \"noderings status\" in a few seconds to check the link.", NamedTextColor.GREEN));
    }

    private void handleUnlink(CommandSender sender) {
        if (!sender.hasPermission("noderings.admin")) {
            sender.sendMessage(Component.text("You need noderings.admin permission to unlink the server.", NamedTextColor.RED));
            return;
        }
        plugin.link("");
        sender.sendMessage(Component.text("[NodeRings] Unlinked. Nothing is sent and NodeRings bans are not enforced.", NamedTextColor.GREEN));
    }

    private void handleExport(CommandSender sender, String from) {
        if (!sender.hasPermission("noderings.admin")) {
            sender.sendMessage(Component.text("You need noderings.admin permission to export bans.", NamedTextColor.RED));
            return;
        }
        if (!"litebans".equalsIgnoreCase(from)) {
            sender.sendMessage(Component.text("Usage: noderings export litebans", NamedTextColor.YELLOW));
            return;
        }
        Plugin liteBans = Bukkit.getPluginManager().getPlugin("LiteBans");
        if (liteBans == null || !liteBans.isEnabled()) {
            sender.sendMessage(Component.text("LiteBans is not running on this server.", NamedTextColor.RED));
            return;
        }
        if (!exporting.compareAndSet(false, true)) {
            sender.sendMessage(Component.text("An export is already running.", NamedTextColor.YELLOW));
            return;
        }
        sender.sendMessage(Component.text("[NodeRings] Reading the LiteBans bans...", NamedTextColor.YELLOW));
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            try {
                LiteBansExport.Result result = LiteBansExport.run(liteBans.getClass().getClassLoader(),
                        plugin.getDataFolder().toPath().resolve("exports"));
                sendExportResult(sender, result);
            } catch (ReflectiveOperationException | SQLException | IOException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "LiteBans export failed", e);
                sender.sendMessage(Component.text("[NodeRings] The export failed; the server log says why.", NamedTextColor.RED));
            } finally {
                exporting.set(false);
            }
        });
    }

    private static void sendExportResult(CommandSender sender, LiteBansExport.Result result) {
        sender.sendMessage(Component.text("[NodeRings] Active bans exported: " + result.bans(), NamedTextColor.GREEN));
        result.files().forEach((file, bans) -> sender.sendMessage(kv(file.toString(), String.valueOf(bans))));
        if (result.files().size() > 1) {
            sender.sendMessage(Component.text("Import each file by itself. A file named \"only\" holds bans of that one server.", NamedTextColor.GRAY));
        }
        if (result.skipped() > 0) {
            sender.sendMessage(Component.text("Left out, because they ban an IP address and no account: " + result.skipped(), NamedTextColor.GRAY));
        }
        if (result.bans() > 0) {
            sender.sendMessage(Component.text("Next: open your ban list on noderings.com and choose Import.", NamedTextColor.GRAY));
        }
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission("noderings.admin")) {
            sender.sendMessage(Component.text("You need noderings.admin permission to reload.", NamedTextColor.RED));
            return;
        }
        plugin.reloadPluginState();
        sender.sendMessage(Component.text("[NodeRings] Configuration reloaded.", NamedTextColor.GREEN));
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage(Component.text("Usage: /" + label + " <status|banner [style]|sync|link <token>|unlink|export litebans|reload>", NamedTextColor.YELLOW));
    }

    private static Component header(String title) {
        return Component.text("=== " + title + " ===", NamedTextColor.GOLD, TextDecoration.BOLD);
    }

    private static Component kv(String key, String value) {
        return Component.text(key + ": ", NamedTextColor.GRAY)
                .append(Component.text(value, NamedTextColor.WHITE));
    }

    private static void sendCopyable(CommandSender sender, String label, String value) {
        if (sender instanceof Player) {
            Component clickable = Component.text(value, NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.copyToClipboard(value))
                    .hoverEvent(HoverEvent.showText(Component.text("Click to copy " + label)));
            sender.sendMessage(Component.text(label + ": ", NamedTextColor.GRAY).append(clickable));
        } else {
            sender.sendMessage(Component.text(label + ": " + value, NamedTextColor.WHITE));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("noderings.use")) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> subs = sender.hasPermission("noderings.admin")
                    ? List.of("status", "banner", "sync", "link", "unlink", "export", "reload")
                    : List.of("status", "banner");
            return subs.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && "export".equalsIgnoreCase(args[0]) && sender.hasPermission("noderings.admin")) {
            return List.of("litebans");
        }
        if (args.length == 2 && "banner".equalsIgnoreCase(args[0])) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return BannerSnippetBuilder.SUPPORTED_STYLES.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }
        return List.of();
    }
}

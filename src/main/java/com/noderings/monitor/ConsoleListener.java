package com.noderings.monitor;

import com.google.gson.JsonObject;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerCommandEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enforces the NodeRings bans before login and reports what happens on the server.
 * Player addresses are never read.
 */
public final class ConsoleListener implements Listener {

    private static final long REFUSED_REPEAT_MS = 60_000;

    private final ConsoleLink link;
    private final PluginConfig.ConsoleConfig config;
    private final Map<UUID, Long> refused = new ConcurrentHashMap<>();

    public ConsoleListener(ConsoleLink link, PluginConfig.ConsoleConfig config) {
        this.link = link;
        this.config = config;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (!config.enforceBans() || event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        long now = System.currentTimeMillis();
        BanList.Ban ban = link.bans().match(event.getUniqueId(), event.getName(), now);
        if (ban == null) {
            return;
        }
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, BanMessage.of(ban));
        refused.values().removeIf(at -> now - at > REFUSED_REPEAT_MS);
        if (refused.putIfAbsent(event.getUniqueId(), now) == null) {
            link.events().add("refused", event.getUniqueId(), event.getName(), ban.reason());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        JsonObject e = ConsoleEvents.event("join", player.getUniqueId(), player.getName(), null);
        e.addProperty("version", clientVersion(player));
        link.events().add(e);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        link.events().add("leave", event.getPlayer().getUniqueId(), event.getPlayer().getName(), null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (config.chat()) {
            link.events().add("chat", event.getPlayer().getUniqueId(), event.getPlayer().getName(), plain(event.message()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        if (!config.deaths()) {
            return;
        }
        Player player = event.getEntity();
        Component message = event.deathMessage();
        JsonObject e = ConsoleEvents.event("death", player.getUniqueId(), player.getName(), message == null ? null : plain(message));
        Player killer = player.getKiller();
        if (killer != null && !killer.equals(player)) {
            e.addProperty("target_id", killer.getUniqueId().toString());
            e.addProperty("target_name", killer.getName());
        }
        link.events().add(e);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (!config.commands() || CommandFilter.isPrivate(event.getMessage())) {
            return;
        }
        Player player = event.getPlayer();
        JsonObject e = ConsoleEvents.event("command", player.getUniqueId(), player.getName(), event.getMessage());
        e.addProperty("op", player.isOp());
        link.events().add(e);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsoleCommand(ServerCommandEvent event) {
        // Command blocks and RCON fire this too.
        if (config.commands() && event.getSender() instanceof ConsoleCommandSender && !CommandFilter.isPrivate(event.getCommand())) {
            link.events().add("command", null, null, event.getCommand());
        }
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @SuppressWarnings("deprecation") // Bukkit has no other way to read the server's protocol version
    private static String clientVersion(Player player) {
        int protocol = player.getProtocolVersion();
        return protocol == Bukkit.getUnsafe().getProtocolVersion() ? Bukkit.getMinecraftVersion() : "protocol " + protocol;
    }
}

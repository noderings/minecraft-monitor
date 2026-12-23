package com.noderings.monitor.velocity;

import com.google.gson.JsonObject;
import com.noderings.monitor.BanList;
import com.noderings.monitor.BanMessage;
import com.noderings.monitor.CommandFilter;
import com.noderings.monitor.ConsoleEvents;
import com.noderings.monitor.ConsoleLink;
import com.noderings.monitor.LoginGuard;
import com.noderings.monitor.PluginConfig.ConsoleConfig;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Enforces the NodeRings bans on the proxy and reports what it sees. Player addresses are never read. */
public final class ProxyListener {

    private final ConsoleLink link;
    private final ConsoleConfig config;
    private final LoginGuard guard;
    private final Set<UUID> joined = ConcurrentHashMap.newKeySet();

    ProxyListener(ConsoleLink link, ConsoleConfig config, Iterable<Player> online) {
        this.link = link;
        this.config = config;
        this.guard = new LoginGuard(link);
        online.forEach(player -> joined.add(player.getUniqueId()));
    }

    @Subscribe(order = PostOrder.EARLY)
    public void onLogin(LoginEvent event) {
        if (!config.enforceBans() || !event.getResult().isAllowed()) {
            return;
        }
        BanList.Ban ban = guard.check(event.getPlayer().getUniqueId(), event.getPlayer().getUsername());
        if (ban != null) {
            event.setResult(ResultedEvent.ComponentResult.denied(BanMessage.of(ban)));
        }
    }

    @Subscribe
    public void onJoin(PostLoginEvent event) {
        Player player = event.getPlayer();
        joined.add(player.getUniqueId());
        JsonObject e = ConsoleEvents.event("join", player.getUniqueId(), player.getUsername(), null);
        e.addProperty("version", player.getProtocolVersion().getMostRecentSupportedVersion());
        link.events().add(e);
    }

    @Subscribe
    public void onSwitch(ServerConnectedEvent event) {
        // The first server is part of the join.
        if (event.getPreviousServer().isPresent()) {
            add("switch", event.getPlayer(), event.getServer().getServerInfo().getName());
        }
    }

    @Subscribe
    public void onLeave(DisconnectEvent event) {
        // Refused logins end here too, without a join.
        if (joined.remove(event.getPlayer().getUniqueId())) {
            add("leave", event.getPlayer(), null);
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public void onChat(PlayerChatEvent event) {
        if (config.chat() && event.getResult().isAllowed()) {
            add("chat", event.getPlayer(), event.getMessage());
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public void onCommand(CommandExecuteEvent event) {
        if (!config.commands() || !event.getResult().isAllowed() || CommandFilter.isPrivate(event.getCommand())) {
            return;
        }
        if (event.getCommandSource() instanceof Player player) {
            add("command", player, "/" + event.getCommand());
        } else if (event.getCommandSource() instanceof ConsoleCommandSource) {
            link.events().add("command", null, null, event.getCommand());
        }
    }

    private void add(String type, Player player, String text) {
        link.events().add(type, player.getUniqueId(), player.getUsername(), text);
    }
}

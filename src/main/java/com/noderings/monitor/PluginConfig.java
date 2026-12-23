package com.noderings.monitor;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public record PluginConfig(
        String publicHost,
        int configuredPort,
        BannerConfig banner,
        GeoDnsConfig geoDns,
        DiscordConfig discord,
        ConsoleConfig console,
        List<String> ipEndpoints
) {
    public static final int DEFAULT_MINECRAFT_PORT = 25565;
    public static final String DEFAULT_API_BASE_URL = "https://api.noderings.com";
    public static final String PUBLIC_SITE_ORIGIN = "https://noderings.com";
    public static final List<String> DEFAULT_IP_ENDPOINTS = List.of(
            "https://api.ipify.org",
            "https://ipv4.icanhazip.com",
            "https://checkip.amazonaws.com"
    );

    public record BannerConfig(String style, String widgetTheme) {
        public BannerConfig {
            style = BannerSnippetBuilder.normalizeStyle(style);
            widgetTheme = BannerSnippetBuilder.normalizeWidgetTheme(widgetTheme);
        }
    }

    public record SrvConfig(
            boolean enabled,
            String recordName,
            int priority,
            int weight,
            int port,
            String target
    ) {
        public SrvConfig {
            recordName = trim(recordName);
            priority = Math.max(0, Math.min(65535, priority));
            weight = Math.max(0, Math.min(65535, weight));
            port = Math.max(0, Math.min(65535, port));
            target = trim(target);
        }
    }

    public record GeoDnsConfig(
            boolean enabled,
            String apiToken,
            String organizationId,
            String zone,
            String recordName,
            int ttl,
            int syncIntervalSeconds,
            SrvConfig srv
    ) {
        public GeoDnsConfig {
            apiToken = trim(apiToken);
            organizationId = trim(organizationId);
            zone = stripTrailingDot(trim(zone).toLowerCase(Locale.ROOT));
            String normalizedRecord = trim(recordName).toLowerCase(Locale.ROOT);
            recordName = normalizedRecord.isEmpty() ? "@" : stripTrailingDot(normalizedRecord);
            ttl = ttl > 0 ? ttl : 300;
            syncIntervalSeconds = Math.max(60, syncIntervalSeconds);
            srv = srv != null ? srv : new SrvConfig(false, "", 0, 5, 0, "");
        }

        public boolean isConfigured() {
            return enabled && !apiToken.isEmpty() && !zone.isEmpty();
        }

        public String fqdn() {
            if (zone.isEmpty()) {
                return "";
            }
            if (recordName.equals("@") || recordName.equals(zone)) {
                return zone;
            }
            if (recordName.endsWith("." + zone)) {
                return recordName;
            }
            return recordName + "." + zone;
        }

        public String effectiveSrvRecordName() {
            if (!srv.recordName().isEmpty()) {
                return stripTrailingDot(srv.recordName().toLowerCase(Locale.ROOT));
            }
            if (recordName.equals("@") || recordName.equals(zone)) {
                return "_minecraft._tcp";
            }
            String relative = recordName.endsWith("." + zone)
                    ? recordName.substring(0, recordName.length() - zone.length() - 1)
                    : recordName;
            return "_minecraft._tcp." + relative;
        }

        public String effectiveSrvTarget() {
            String raw = !srv.target().isEmpty() ? srv.target() : fqdn();
            if (raw.isEmpty()) {
                return "";
            }
            return raw.endsWith(".") ? raw : raw + ".";
        }

        public int effectiveSrvPort(int serverEffectivePort) {
            return srv.port() > 0 ? srv.port() : serverEffectivePort;
        }

        public String srvRdata(int serverEffectivePort) {
            return srv.priority() + " " + srv.weight() + " " + effectiveSrvPort(serverEffectivePort) + " " + effectiveSrvTarget();
        }
    }

    public record DiscordConfig(
            boolean enabled,
            String webhookUrl,
            boolean notifyOnStart,
            boolean notifyOnStop,
            int statusIntervalSeconds,
            boolean includeBannerImage,
            String serverName
    ) {
        public DiscordConfig {
            webhookUrl = trim(webhookUrl);
            statusIntervalSeconds = Math.max(0, statusIntervalSeconds);
            serverName = trim(serverName);
        }

        public boolean isConfigured() {
            return enabled && (webhookUrl.startsWith("https://") || webhookUrl.startsWith("http://"));
        }
    }

    /** The link to the server's NodeRings page. */
    public record ConsoleConfig(String token, boolean chat, boolean commands, boolean deaths, boolean enforceBans) {
        public ConsoleConfig {
            token = trim(token);
        }

        public boolean isConfigured() {
            return isToken(token);
        }

        public static boolean isToken(String value) {
            return value != null && value.matches("nrl_[A-Za-z0-9_-]{32,48}");
        }
    }

    public PluginConfig {
        publicHost = stripTrailingDot(trim(publicHost));
        configuredPort = Math.max(0, Math.min(65535, configuredPort));
        banner = banner != null ? banner : new BannerConfig("banner", "dark");
        geoDns = geoDns != null ? geoDns : new GeoDnsConfig(false, "", "", "", "@", 300, 300, null);
        discord = discord != null ? discord : new DiscordConfig(false, "", true, true, 0, true, "");
        console = console != null ? console : new ConsoleConfig("", true, true, true, true);
        ipEndpoints = (ipEndpoints == null || ipEndpoints.isEmpty()) ? DEFAULT_IP_ENDPOINTS : List.copyOf(ipEndpoints);
    }

    public int effectivePort(int runtimeServerPort) {
        if (configuredPort > 0) {
            return configuredPort;
        }
        return runtimeServerPort > 0 ? runtimeServerPort : DEFAULT_MINECRAFT_PORT;
    }

    public String resolveDisplayHost(String detectedPublicIp) {
        if (!publicHost.isEmpty()) {
            return publicHost;
        }
        if (geoDns.isConfigured() && !geoDns.fqdn().isEmpty()) {
            return geoDns.fqdn();
        }
        String ip = trim(detectedPublicIp);
        return ip.isEmpty() ? null : ip;
    }

    public static PluginConfig fromFileConfiguration(FileConfiguration cfg) {
        String publicHost = cfg.getString("server.public-host", "");
        int port = cfg.getInt("server.port", 0);

        BannerConfig banner = new BannerConfig(
                cfg.getString("banner.style", "banner"),
                cfg.getString("banner.widget-theme", "dark")
        );

        SrvConfig srv = new SrvConfig(
                cfg.getBoolean("geodns.srv.enabled", false),
                cfg.getString("geodns.srv.record-name", ""),
                cfg.getInt("geodns.srv.priority", 0),
                cfg.getInt("geodns.srv.weight", 5),
                cfg.getInt("geodns.srv.port", 0),
                cfg.getString("geodns.srv.target", "")
        );

        GeoDnsConfig geoDns = new GeoDnsConfig(
                cfg.getBoolean("geodns.enabled", false),
                cfg.getString("geodns.api-token", ""),
                cfg.getString("geodns.organization-id", ""),
                cfg.getString("geodns.zone", ""),
                cfg.getString("geodns.record-name", "play"),
                cfg.getInt("geodns.ttl", 300),
                cfg.getInt("geodns.sync-interval-seconds", 300),
                srv
        );

        DiscordConfig discord = new DiscordConfig(
                cfg.getBoolean("discord.enabled", false),
                cfg.getString("discord.webhook-url", ""),
                cfg.getBoolean("discord.notify-on-start", true),
                cfg.getBoolean("discord.notify-on-stop", true),
                cfg.getInt("discord.status-interval-seconds", 0),
                cfg.getBoolean("discord.include-banner-image", true),
                cfg.getString("discord.server-name", "")
        );

        ConsoleConfig console = new ConsoleConfig(
                cfg.getString("console.token", ""),
                cfg.getBoolean("console.send-chat", true),
                cfg.getBoolean("console.send-commands", true),
                cfg.getBoolean("console.send-deaths", true),
                cfg.getBoolean("console.enforce-bans", true)
        );

        List<String> rawEndpoints = cfg.getStringList("ip-detection.endpoints");
        List<String> cleanedEndpoints = new ArrayList<>();
        for (String endpoint : rawEndpoints) {
            String trimmed = trim(endpoint);
            if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
                cleanedEndpoints.add(trimmed);
            }
        }

        return new PluginConfig(
                publicHost,
                port,
                banner,
                geoDns,
                discord,
                console,
                cleanedEndpoints.isEmpty() ? DEFAULT_IP_ENDPOINTS : cleanedEndpoints
        );
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String stripTrailingDot(String value) {
        String s = value;
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}

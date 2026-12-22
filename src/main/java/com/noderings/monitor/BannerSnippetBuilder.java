package com.noderings.monitor;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Generates live NodeRings Minecraft status page URLs, embeddable SVG/PNG badges,
 * JSON status URLs, and copyable Markdown/HTML/iframe snippets.
 */
public final class BannerSnippetBuilder {

    public static final String DEFAULT_STYLE = "banner";
    public static final String FLAT_STYLE = "flat";

    public static final List<String> SUPPORTED_STYLES = List.of(
            "flat", "flat-square", "pixel", "neon", "glass",
            "banner", "meter", "terminal", "arcade", "pulse"
    );

    public static final List<String> SUPPORTED_WIDGET_THEMES = List.of("dark", "light", "neon");

    private record StyleSpec(Integer width, int height) {}

    private static final Map<String, StyleSpec> STYLE_SPECS = Map.ofEntries(
            Map.entry("flat", new StyleSpec(null, 20)),
            Map.entry("flat-square", new StyleSpec(null, 20)),
            Map.entry("pixel", new StyleSpec(null, 28)),
            Map.entry("neon", new StyleSpec(null, 28)),
            Map.entry("glass", new StyleSpec(280, 64)),
            Map.entry("banner", new StyleSpec(468, 60)),
            Map.entry("meter", new StyleSpec(null, 56)),
            Map.entry("terminal", new StyleSpec(null, 28)),
            Map.entry("arcade", new StyleSpec(null, 44)),
            Map.entry("pulse", new StyleSpec(null, 24))
    );

    public record Snippets(
            String host,
            int port,
            String style,
            String statusPageUrl,
            String svgUrl,
            String pngUrl,
            String jsonUrl,
            String widgetUrl,
            String markdown,
            String html,
            String iframe
    ) {}

    private BannerSnippetBuilder() {}

    public static String normalizeStyle(String rawStyle) {
        if (rawStyle == null || rawStyle.isBlank()) {
            return DEFAULT_STYLE;
        }
        String lower = rawStyle.trim().toLowerCase(Locale.ROOT);
        return SUPPORTED_STYLES.contains(lower) ? lower : DEFAULT_STYLE;
    }

    public static String normalizeWidgetTheme(String rawTheme) {
        if (rawTheme == null || rawTheme.isBlank()) {
            return "dark";
        }
        String lower = rawTheme.trim().toLowerCase(Locale.ROOT);
        return SUPPORTED_WIDGET_THEMES.contains(lower) ? lower : "dark";
    }

    public static String statusPageUrl(String host, int port) {
        String cleanHost = cleanHost(host);
        StringBuilder sb = new StringBuilder(PluginConfig.PUBLIC_SITE_ORIGIN)
                .append("/game-tools/minecraft-server-status?game=minecraft&host=")
                .append(encodeQuery(cleanHost));
        if (isNonDefaultPort(port)) {
            sb.append("&port=").append(port);
        }
        return sb.toString();
    }

    public static String badgeUrl(String host, int port, String format, String style) {
        String cleanHost = cleanHost(host);
        String normalizedStyle = normalizeStyle(style);
        StringBuilder query = new StringBuilder();
        if (isNonDefaultPort(port)) {
            query.append("port=").append(port);
        }
        if (!"json".equals(format) && !FLAT_STYLE.equals(normalizedStyle)) {
            if (!query.isEmpty()) {
                query.append('&');
            }
            query.append("style=").append(encodeQuery(normalizedStyle));
        }
        StringBuilder url = new StringBuilder(PluginConfig.PUBLIC_SITE_ORIGIN)
                .append("/api/game-badge/minecraft/")
                .append(encodePathSegment(cleanHost))
                .append('.')
                .append(format);
        if (!query.isEmpty()) {
            url.append('?').append(query);
        }
        return url.toString();
    }

    public static String widgetUrl(String host, int port, String widgetTheme) {
        String cleanHost = cleanHost(host);
        String theme = normalizeWidgetTheme(widgetTheme);
        StringBuilder sb = new StringBuilder(PluginConfig.PUBLIC_SITE_ORIGIN)
                .append("/game-tools/widget?game=minecraft&host=")
                .append(encodeQuery(cleanHost));
        if (isNonDefaultPort(port)) {
            sb.append("&port=").append(port);
        }
        if (!"dark".equals(theme)) {
            sb.append("&theme=").append(encodeQuery(theme));
        }
        return sb.toString();
    }

    public static Snippets build(String host, int port, String style, String widgetTheme) {
        String cleanHost = cleanHost(host);
        int effectivePort = port > 0 ? port : PluginConfig.DEFAULT_MINECRAFT_PORT;
        String normalizedStyle = normalizeStyle(style);
        StyleSpec spec = STYLE_SPECS.getOrDefault(normalizedStyle, STYLE_SPECS.get(DEFAULT_STYLE));

        String pageUrl = statusPageUrl(cleanHost, effectivePort);
        String svgUrl = badgeUrl(cleanHost, effectivePort, "svg", normalizedStyle);
        String pngUrl = badgeUrl(cleanHost, effectivePort, "png", normalizedStyle);
        String jsonUrl = badgeUrl(cleanHost, effectivePort, "json", normalizedStyle);
        String widget = widgetUrl(cleanHost, effectivePort, widgetTheme);

        String alt = cleanHost + " Minecraft Server Status";
        String markdown = "[![" + escapeMarkdown(alt) + "](" + svgUrl + ")](" + pageUrl + ")";

        StringBuilder html = new StringBuilder()
                .append("<a href=\"").append(escapeHtml(pageUrl)).append("\">")
                .append("<img src=\"").append(escapeHtml(svgUrl)).append("\" alt=\"").append(escapeHtml(alt)).append('"');
        if (spec.width() != null) {
            html.append(" width=\"").append(spec.width()).append('"');
        }
        html.append(" height=\"").append(spec.height()).append("\"></a>");

        String iframe = "<iframe src=\"" + escapeHtml(widget) + "\" title=\"" + escapeHtml(alt)
                + "\" width=\"320\" height=\"132\" loading=\"lazy\" style=\"border:0\"></iframe>";

        return new Snippets(
                cleanHost,
                effectivePort,
                normalizedStyle,
                pageUrl,
                svgUrl,
                pngUrl,
                jsonUrl,
                widget,
                markdown,
                html.toString(),
                iframe
        );
    }

    private static boolean isNonDefaultPort(int port) {
        return port > 0 && port != PluginConfig.DEFAULT_MINECRAFT_PORT;
    }

    private static String cleanHost(String host) {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Host must not be blank");
        }
        String trimmed = host.trim().toLowerCase(Locale.ROOT);
        while (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String encodeQuery(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String escapeHtml(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static String escapeMarkdown(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("[", "\\[")
                .replace("]", "\\]")
                .replace("(", "\\(")
                .replace(")", "\\)");
    }
}

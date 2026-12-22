# NodeRings Monitor for Minecraft

Lightweight, open-source Paper 1.21.x plugin by the **NodeRings team** for live Minecraft server status, embeddable status banners, optional Free GeoDNS A + SRV sync, and Discord webhook updates.

Compatible with **Paper**, **Purpur**, and **Folia** on Java 21, with zero shaded runtime dependencies (all HTTP calls run asynchronously via `java.net.http.HttpClient`).

## Screenshots

![NodeRings Live Minecraft Status Widgets and 10 SVG Badge Styles](docs/screenshots/status-page.png)

![NodeRingsMonitor v1.0.0 Paper 1.21.4 Console Output and Live Badges](docs/screenshots/console-and-badges.png)

## Features

- **`/noderings status`** (alias `/nr status`): Shows server version, online/max players, detected public IPv4, Free GeoDNS sync state, and a clickable [NodeRings Minecraft Server Status](https://noderings.com/game-tools/minecraft-server-status) link. Works in-game and from the server console.
- **`/noderings banner [style]`**: Prints ready-to-paste SVG, PNG, Markdown, HTML, and iframe status widget snippets for server lists, forums, and websites. Supports all 10 NodeRings badge styles (`flat`, `flat-square`, `pixel`, `neon`, `glass`, `banner`, `meter`, `terminal`, `arcade`, `pulse`).
- **Optional Free GeoDNS A + `_minecraft._tcp` SRV Sync**: Automatically detects your server's public IPv4 on startup and on a configurable interval, then upserts your `A` record (and optional `_minecraft._tcp` `SRV` record for non-default ports) via `https://api.noderings.com` whenever the IP changes.
- **Optional Discord Webhook Updates**: Posts server start/stop notifications and optional periodic player-count status embeds with a live NodeRings PNG status banner.

## Installation

1. Download `noderings-minecraft-monitor-1.0.0.jar` from [Releases](https://github.com/noderings/minecraft-monitor/releases).
2. Drop the JAR into your server's `plugins/` folder and start the server.
3. Edit `plugins/NodeRingsMonitor/config.yml` (optional — `/noderings status` and `/noderings banner` work out of the box).
4. Run `/noderings reload` to apply changes without restarting.

## Commands & Permissions

| Command | Description | Permission |
| --- | --- | --- |
| `/noderings status` | Show server status, public IPv4, GeoDNS sync status, and status page link | `noderings.use` (default: op) |
| `/noderings banner [style]` | Print copyable SVG/PNG/Markdown/HTML/iframe status banner snippets | `noderings.use` (default: op) |
| `/noderings sync` | Force an immediate public IP check and Free GeoDNS upsert | `noderings.admin` (default: op) |
| `/noderings reload` | Reload `config.yml` and reschedule background tasks | `noderings.admin` (default: op) |

## Configuration

All external integrations are disabled by default until configured in `plugins/NodeRingsMonitor/config.yml`:

- **Free GeoDNS sync**: Create a free zone and API token on [noderings.com](https://noderings.com), set `geodns.enabled: true`, fill in `api-token` and `zone`, and optionally enable `geodns.srv.enabled: true` if your server runs on a custom port.
- **Discord webhooks**: Set `discord.enabled: true` and paste your Discord channel webhook URL in `discord.webhook-url`.

## Building from Source

Requires JDK 21:

```bash
./gradlew test build
```

The compiled plugin JAR is written to `build/libs/noderings-minecraft-monitor-1.0.0.jar`.

## About NodeRings

[NodeRings](https://noderings.com) is a marketplace for VPS providers, founded in 2025, with free GeoDNS and game server status tools.

## License

MIT — see [LICENSE](LICENSE).

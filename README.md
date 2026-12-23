# NodeRings Monitor for Minecraft

Lightweight, open-source Paper 1.21.x plugin by the **NodeRings team** for live Minecraft server status, embeddable status banners, optional Free GeoDNS A + SRV sync, and Discord webhook updates.

Compatible with **Paper**, **Purpur**, and **Folia** on Java 21, and with the **Velocity** proxy 3.5 and 4.4 for the live console and ban lists, with zero shaded runtime dependencies (all HTTP calls run asynchronously via `java.net.http.HttpClient`).

## Screenshots

![NodeRings Live Minecraft Status Widgets and 10 SVG Badge Styles](docs/screenshots/status-page.png)

![NodeRingsMonitor v1.0.0 Paper 1.21.4 Console Output and Live Badges](docs/screenshots/console-and-badges.png)

## Features

- **`/noderings status`** (alias `/nr status`): Shows server version, online/max players, detected public IPv4, Free GeoDNS sync state, and a clickable [NodeRings Minecraft Server Status](https://noderings.com/game-tools/minecraft-server-status) link. Works in-game and from the server console.
- **`/noderings banner [style]`**: Prints ready-to-paste SVG, PNG, Markdown, HTML, and iframe status widget snippets for server lists, forums, and websites. Supports all 10 NodeRings badge styles (`flat`, `flat-square`, `pixel`, `neon`, `glass`, `banner`, `meter`, `terminal`, `arcade`, `pulse`).
- **Optional Free GeoDNS A + `_minecraft._tcp` SRV Sync**: Automatically detects your server's public IPv4 on startup and on a configurable interval, then upserts your `A` record (and optional `_minecraft._tcp` `SRV` record for non-default ports) via `https://api.noderings.com` whenever the IP changes.
- **Optional Discord Webhook Updates**: Posts server start/stop notifications and optional periodic player-count status embeds with a live NodeRings PNG status banner.

- **Optional Live Console and Ban Lists**: Links the server to its page on NodeRings with one token and no open port. Joins, leaves, chat, deaths and commands show up live there, and the bans on your NodeRings ban lists are enforced before login, also while NodeRings cannot be reached.

## Installation

1. Download `noderings-minecraft-monitor-1.3.0.jar` from [Releases](https://github.com/noderings/minecraft-monitor/releases).
2. Drop the JAR into your server's `plugins/` folder and start the server.
3. Edit `plugins/NodeRingsMonitor/config.yml` (optional — `/noderings status` and `/noderings banner` work out of the box).
4. Run `/noderings reload` to apply changes without restarting.

## Commands & Permissions

| Command | Description | Permission |
| --- | --- | --- |
| `/noderings status` | Show server status, public IPv4, GeoDNS sync status, and status page link | `noderings.use` (default: op) |
| `/noderings banner [style]` | Print copyable SVG/PNG/Markdown/HTML/iframe status banner snippets | `noderings.use` (default: op) |
| `/noderings sync` | Force an immediate public IP check and Free GeoDNS upsert | `noderings.admin` (default: op) |
| `noderings link <token>` | Link the server to its NodeRings page (server console only, because the token is a secret) | `noderings.admin` (default: op) |
| `/noderings unlink` | Remove the link: nothing is sent and NodeRings bans are no longer enforced | `noderings.admin` (default: op) |
| `/noderings export litebans` | Write the active LiteBans bans to CSV files for a NodeRings ban list | `noderings.admin` (default: op) |
| `/noderings reload` | Reload `config.yml` and reschedule background tasks | `noderings.admin` (default: op) |

## Configuration

All external integrations are disabled by default until configured in `plugins/NodeRingsMonitor/config.yml`:

- **Free GeoDNS sync**: Create a free zone and API token on [noderings.com](https://noderings.com), set `geodns.enabled: true`, fill in `api-token` and `zone`, and optionally enable `geodns.srv.enabled: true` if your server runs on a custom port.
- **Discord webhooks**: Set `discord.enabled: true` and paste your Discord channel webhook URL in `discord.webhook-url`.

- **Live console and ban lists**: Verify your server on [noderings.com](https://noderings.com), open its console page, create a plugin token and run `noderings link <token>` in the server console.

## What the Live Console Sends

Nothing until you link the server. After that, over HTTPS to `https://api.noderings.com`:

- Joins and leaves (UUID, name, client version), and logins refused by a NodeRings ban.
- Public chat, deaths, and commands run by players and in the server console. Turn each off with `console.send-chat`, `console.send-deaths` and `console.send-commands`.

Never sent: player IP addresses, account commands such as `/login` and `/register`, and private messages such as `/msg` and `/r`.

Bans are read every 30 seconds and kept in `plugins/NodeRingsMonitor/bans-cache.json`. A ban names a player by UUID or by name. On a server with `online-mode=false` and no proxy that checks accounts, players choose their own name, so a ban only holds for that name.

## Velocity Networks

The same JAR runs on a Velocity proxy. Put it in the proxy's `plugins/` folder, restart, and run `noderings link <token>` in the proxy console, with the token of the address your players connect to.

- Players on your NodeRings ban lists are refused at the proxy, before they reach any server, and removed within 30 seconds if they are banned while online.
- The live console shows chat, joins and commands of the whole network, and when a player moves to another server.
- Settings are in `plugins/noderings-monitor/config.properties`; run `noderings reload` after a change. The commands `status`, `link`, `unlink` and `reload` work in the proxy console only.
- Do not use the same token on the servers behind the proxy as well, or chat and joins arrive twice.
- Status banners, DNS sync, Discord messages, deaths and the LiteBans export stay features of the Paper plugin.
- Because players could otherwise go around the proxy, keep your servers reachable from the proxy only, and turn on Velocity's player info forwarding.

## Moving Bans from LiteBans

Run `noderings export litebans`. It reads the active bans through the LiteBans API, whichever database you use, and writes CSV files to `plugins/NodeRingsMonitor/exports/`. Then open your ban list on [noderings.com](https://noderings.com) and import the files.

- Bans go by UUID, so a player who changes their name stays banned.
- Lifted and expired bans are left out, and so are bans of an IP address without an account. IP addresses are never written to the files.
- Bans that LiteBans limits to one server go to their own `litebans-only-<server>.csv`.
- LiteBans is not changed. Mutes and warnings stay there.

## Building from Source

Requires JDK 21:

```bash
./gradlew test build
```

The compiled plugin JAR is written to `build/libs/noderings-minecraft-monitor-1.3.0.jar`.

## About NodeRings

[NodeRings](https://noderings.com) is a marketplace for VPS providers, founded in 2025, with free GeoDNS and game server status tools.

## License

MIT — see [LICENSE](LICENSE).

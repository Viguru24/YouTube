# Vixz Cross-Device Sync Server

Lightweight, zero-dependency Python synchronization server ([sync_server.py](file:///e:/Documents/GitHub/Youtube/server/sync_server.py)) for Vixz (Windows Desktop & Android).
Synchronizes watched video IDs, playback resume positions, favorites, disliked videos/channels, and subscribed channels across your PC and phone using SQLite (`sync.db`). *(Note: an `algorithm_settings` table is initialized in the database schema, while active HTTP sync endpoints exchange watched history, favorites, dislikes, and subscriptions.)*

> Docker is intentionally omitted — run the sync service directly with Python 3.8+ or via `systemd`.

---

## Quick Start (Native Python — Zero Dependencies)

Runs directly with the Python standard library on any Linux or Windows host:

```bash
cd server

# Run directly on default port 8088 (optional: pass an auth token)
python3 sync_server.py --port 8088 --token "your-secret-token"
```

### Environment Variables & CLI Flags
- `--port` / `PORT` (default: `8088`): HTTP listen port. Note that Android/Windows UI placeholders show `http://192.168.1.100:8089` as an example; pass `--port 8089` (or set `PORT=8089`) if you expose that port directly instead of reverse-proxying.
- `--token` / `SYNC_TOKEN` (default: empty — auth disabled if unset): Optional shared token checked against `X-API-Key`, `Authorization: Bearer <token>`, or `?token=<token>`.
- `SYNC_DB_PATH` (default: `sync.db`): Path to the SQLite database file.

### HTTP Endpoints ([sync_server.py](file:///e:/Documents/GitHub/Youtube/server/sync_server.py))
- `GET /` and `GET /health`: Service health and counts (`totalWatched`, `totalFavorites`, `serverTime`).
- `GET /api/v1/sync`: Returns up to the 500 most recent watched items (`LIMIT 500`), favorites, disliked videos/channels, and sanitized subscribed channels.
- `POST /api/v1/sync/watched`: Records a watched video and playback resume position.
- `POST /api/v1/sync/full`: Two-way merge of watched videos, favorites, dislikes, and subscribed channels.

---

## Systemd Background Service (Linux)

Create `/etc/systemd/system/vixz-sync.service`:

```ini
[Unit]
Description=Vixz Sync Server
After=network.target

[Service]
Type=simple
User=root
WorkingDirectory=/opt/vixz/server
Environment="PORT=8088"
Environment="SYNC_DB_PATH=/opt/vixz/server/sync.db"
ExecStart=/usr/bin/python3 /opt/vixz/server/sync_server.py --port 8088 --token "your-secret-token"
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
```

Enable and start:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now vixz-sync
```

---

## Connecting Your Clients

Both clients support overriding the server URL and token via UI settings or `local.properties` (`VPS_SERVER_URL`, `VPS_API_KEY`):

- **Android App** ([SettingsDialog.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/SettingsDialog.kt#L1430-L1524), [VpsSyncManager.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/remote/VpsSyncManager.kt#L31-L59)):
  1. Open **Settings** and scroll to **☁️ VPS Cross-Device Cloud Sync** (auto-sync defaults to enabled; default fallback URL uses `https://api.cosmowhisper.com/vixz`).
  2. Enter your server URL and optional API Token / Key.
  3. Tap **⚡ Test Connection & Sync**.
- **Windows Desktop** ([MainWindow.AiCopilot.cs](file:///e:/Documents/GitHub/Youtube/windows/VixzDesktop/MainWindow.AiCopilot.cs#L559-L672), [VpsSyncService.cs](file:///e:/Documents/GitHub/Youtube/windows/VixzDesktop/Services/VpsSyncService.cs#L26-L37)):
  1. Click **☁️ Sync** in the title bar or **☁️ Cloud Sync** in the left sidebar to open the **☁️ VPS Cross-Device Cloud Sync** window (auto-sync runs every 5 minutes when enabled).
  2. Enter your VPS Server URL and optional API Key / Access Token.
  3. Click **⚡ Test & Sync Now** or **Save Settings**.

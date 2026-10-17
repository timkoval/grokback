# Grokback

<p align="center">
  <img src="branding/icon-512.png" width="128" height="128" alt="Grokback icon">
</p>

**Unofficial Android remote for [Grok Build](https://docs.x.ai/build/overview).** Pair a phone with `grok agent serve` on a machine you already run, then attach to sessions, stream the transcript, send prompts (including voice), approve tools, and preview **host artifacts by MIME**. Grok Build is the engineering agent; Grokback is the console. KiCad is one artifact kind, not the app.

Not affiliated with xAI / SpaceXAI. The launcher mark is a Grok-inspired star, not an official logo. This is not Grok on the phone, not grok.com Build Mode, and not a replacement for the desktop TUI.

The host agent is the brain. The phone is an ACP client. A desktop TUI (`tui/`, binary `grokback`) speaks the same two transports.

## What you get

- Pair once by scanning a QR (ACP WebSocket + secret **and** optional bridge URL + token). Later launches open the session list — no login screen if a host is already saved
- Session list from local cache, or from the host via `grokback-bridge`
- TUI-dense transcript (monospace, no chat bubbles): markdown, GFM tables, context chip, turn status
- Context breakdown (used / window) from `_x.ai/session/info`
- Turn chrome: Thinking / Responding / tools, elapsed clock, per-turn tokens, retry / compact
- Permission bar (Approve / Deny). Do **not** start the host with `--always-approve` if you want this
- `/` command palette, `/compact`, `/context`, autoscroll (Settings)
- Self-update: install a newer APK from the same Tailscale bridge
- Voice into the composer
- Reconnect + foreground keep-alive while a turn is running
- **art** in the session status bar (next to **set** / **list**) opens the host artifact index, grouped by kind (`kicad/`, `plots/`, `docs/`, `builds/`). **save** writes to `Downloads/Grokback`; **share** opens the system sheet. Tap **art** again to return to the transcript.

## Architecture

```
phone  Grokback (Compose)
          │  WSS  ACP JSON-RPC   Authorization: Bearer <secret>
          ▼
host   grok agent serve :2419 /ws
          ▲
          │  HTTP  (optional)
phone  ───┴── grokback-bridge :7429
                 ~/.grok/sessions, artifact index, pairing QR, APK updates
```

Transport is ACP over WebSocket, not SSH and not PTY scraping. Prefer [Tailscale Serve](https://tailscale.com/kb/1242/tailscale-serve) (tailnet-only HTTPS). Do not use Funnel (public internet).

## Host

```bash
export GROK_AGENT_SECRET=devsecret-change-me
# Do NOT pass --always-approve if you want the permission bar.
grok agent serve --bind 0.0.0.0:2419 --secret "$GROK_AGENT_SECRET"
```

Leave that process running. Restarting it drops the ACP session the phone attached to.

### Tailscale Serve (recommended)

Serve does not strip path prefixes, and `/` is often already taken. Extra HTTPS ports work:

```bash
sudo tailscale serve --bg --https=8443 http://127.0.0.1:2419
sudo tailscale serve --bg --https=8444 http://127.0.0.1:7429
```

Then pair with `wss://<magicdns>.ts.net:8443/ws` and `https://<magicdns>.ts.net:8444`.

### Bridge config

Copy [bridge/grokback-bridge.toml.example](bridge/grokback-bridge.toml.example) to a **gitignored** `grokback-bridge.toml` and fill secrets. The filled file is never committed.

```bash
cp bridge/grokback-bridge.toml.example bridge/grokback-bridge.toml
# edit agent_secret, pair_ws, pair_bridge, apk
cargo build --manifest-path bridge/Cargo.toml --release
bridge/target/release/grokback-bridge
# or: grokback-bridge /path/to/grokback-bridge.toml
# or: GROKBACK_BRIDGE_CONFIG=/path/to/grokback-bridge.toml grokback-bridge
```

The binary looks for a config in this order: `--config` / positional path / `GROKBACK_BRIDGE_CONFIG` / `./grokback-bridge.toml` / `./bridge/grokback-bridge.toml` / `~/.grok/grokback-bridge.toml`.

CLI flags and env still override the file (`GROK_AGENT_SECRET`, `--apk`, …). Put **public** Serve URLs in `pair_ws` / `pair_bridge`, not `127.0.0.1`. The process prints a pairing bearer once (`token` in the TOML, or `GROKBACK_BRIDGE_TOKEN`).

```
GET  /v1/health
GET  /v1/sessions
POST /v1/sessions/{id}/attach
GET  /v1/artifacts?session=<id>
GET  /v1/artifacts/index
GET  /v1/artifacts/{urlencoded-path}
GET  /v1/sessions/{id}/updates?after=<byte|-1>
GET  /v1/app/latest
GET  /v1/app/apk
```

More in [bridge/README.md](bridge/README.md).

## Pairing

1. Start `grok agent serve` and `grokback-bridge`.
2. Scan the QR the bridge prints. Payload:

```json
{
  "grokback": 1,
  "name": "desk",
  "ws": "wss://<magicdns>.ts.net:8443/ws",
  "secret": "<GROK_AGENT_SECRET>",
  "bridge": "https://<magicdns>.ts.net:8444",
  "bridgeToken": "<token>"
}
```

3. Open a session (new with a real `cwd`, or attach to one the bridge listed).

After that, the phone keeps `ws` + secret (EncryptedSharedPreferences) and opens the **session list** on launch. Use **hosts** on that screen to re-pair. Manual fields remain as a fallback for the first pair.

Legacy payloads with `"scrollback": 1` still parse. `ws` may be `host:port`, `http(s)://`, or `ws(s)://`. `*.ts.net` defaults to `wss`. The client appends `/ws` if missing.

## Build the Android app

JDK 17+ and an Android SDK. Point `local.properties` at the SDK (`sdk.dir=…`). That file is gitignored.

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Sideload `app/build/outputs/apk/debug/app-debug.apk` once. Package id is `dev.grokback.app`. Later drops can go through in-app update (below).

Xiaomi / HyperOS: enable **Install via USB** for adb, and **Install unknown apps** for Grokback when using self-update.

## Self-update

The phone installs a newer APK from the **same bridge**. In-place update (pairing stays). Android still shows a system confirm; silent install is not possible.

1. Bump `versionCode` / `versionName` in `app/build.gradle.kts` and `./gradlew :app:assembleDebug`.
2. Point `apk` in `grokback-bridge.toml` at that file (Gradle writes `output-metadata.json` beside it). Restart the bridge so it re-reads metadata.
3. On the phone: session list shows `update  x.y  ·  settings`, or **settings → check → install**.

Keep the older build on the phone; only the host APK needs to be newer.

```
GET /v1/app/latest   # { available, versionCode, versionName, sha256, size }
GET /v1/app/apk
```

Same `Authorization: Bearer` as the rest of the bridge.

## Settings

From the session list: **settings**.

- **autoscroll** — follow new output (default on). Scroll up to pause; **↓ latest** resumes
- **app** — installed vs host `versionCode`; **check** / **install** when the host APK is newer

## Fake agent (no grok binary)

```bash
python3 fake-acp/server.py --bind 0.0.0.0:2419 --secret devsecret-change-me
```

Enough for pairing, a dummy transcript, and permission UI.

## Security

- Pairing secret and bridge token live in EncryptedSharedPreferences. They are never logged.
- Do not commit `grokback-bridge.toml`. The example file has placeholders only.
- Scope the listener to the tailnet. Serve, not Funnel.
- `always-approve` / yolo mode is a pairing checkbox and is dangerous; leave it off unless you mean it.
- The phone does not execute tools against the repo. Approvals go to the host agent.

## Repo

- [SPEC.md](SPEC.md) — product source of truth
- [AGENTS.md](AGENTS.md) — rules for coding agents working in this tree
- [CONTRIBUTING.md](CONTRIBUTING.md) — build and PR notes
- `app/` — Kotlin / Jetpack Compose
- `bridge/` — optional Rust helper + TOML example
- `fake-acp/` — WebSocket fixture
- `docs/` — command map, manual test
- `branding/` — launcher source

## License

Apache-2.0. See [LICENSE](LICENSE).

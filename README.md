# Grokback

<p align="center">
  <img src="branding/icon-512.png" width="128" height="128" alt="Grokback icon">
</p>

**Unofficial Android remote for [Grok Build](https://docs.x.ai/build/overview).** Pair a phone with `grok agent serve` on a machine you already run, then attach to sessions, stream the transcript, send prompts (including voice), approve tools, and preview HTML artifacts.

Not affiliated with xAI / SpaceXAI. The launcher mark is a Grok-inspired star, not an official logo. This is not Grok on the phone, not grok.com Build Mode, and not a replacement for the desktop TUI.

The host agent is the brain. The phone is an ACP client.

## What you get

- Pair by scanning a QR (ACP WebSocket + secret **and** optional bridge URL + token)
- Session list from local cache, or from the host via `grokback-bridge`
- TUI-dense transcript (monospace, no chat bubbles): markdown, GFM tables, context chip, turn status
- Context breakdown (used / window) from `_x.ai/session/info`
- Turn chrome: Thinking / Responding / tools, elapsed clock, per-turn tokens, retry / compact
- Permission bar (Approve / Deny). Do **not** start the host with `--always-approve` if you want this
- `/` command palette, `/compact`, `/context`, autoscroll (toggle in Settings)
- Voice into the composer
- Reconnect + foreground keep-alive while a turn is running
- HTML artifact preview when the bridge can serve `~/agent-artifacts`

## Architecture

```
phone  Grokback (Compose)
          │  WSS  ACP JSON-RPC   Authorization: Bearer <secret>
          ▼
host   grok agent serve :2419 /ws
          ▲
          │  HTTP  (optional)
phone  ───┴── grokback-bridge :7429
                 ~/.grok/sessions, artifacts, pairing QR
```

Transport is ACP over WebSocket, not SSH and not PTY scraping. Prefer [Tailscale Serve](https://tailscale.com/kb/1242/tailscale-serve) (tailnet-only HTTPS). Do not use Funnel (public internet).

## Pairing

1. Start `grok agent serve` and, optionally, `grokback-bridge`.
2. The bridge prints a QR whose JSON is:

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

3. In the app: **scan pairing QR**. Manual fields remain as a fallback.
4. Open a session (new with a real `cwd`, or attach to one the bridge listed).

Legacy payloads with `"scrollback": 1` still parse.

`ws` may be `host:port`, `http(s)://`, or `ws(s)://`. `*.ts.net` defaults to `wss`. The client appends `/ws` if missing.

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

### Bridge (session list + artifacts + QR)

Copy `bridge/grokback-bridge.toml.example` to `bridge/grokback-bridge.toml` (gitignored). Put `agent_secret`, Tailscale URLs, and `apk` there. Then:

```bash
bridge/target/release/grokback-bridge
# or: grokback-bridge /path/to/grokback-bridge.toml
```

CLI flags and env still override the file. Pass public Serve URLs in `pair_ws` / `pair_bridge`, not `127.0.0.1`. The process prints the bearer token once (`token` in the TOML, or `GROKBACK_BRIDGE_TOKEN`).

```
GET  /v1/health
GET  /v1/sessions
POST /v1/sessions/{id}/attach
GET  /v1/artifacts?session=<id>
GET  /v1/artifacts/{urlencoded-path}
GET  /v1/sessions/{id}/updates?after=<byte|-1>
```

More in [bridge/README.md](bridge/README.md).

## Build the Android app

JDK 17+ and an Android SDK. Point `local.properties` at the SDK (`sdk.dir=…`). That file is gitignored.

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Install `app/build/outputs/apk/debug/app-debug.apk`. Package id is `dev.grokback.app`.

Xiaomi / HyperOS: enable **Install via USB** (and USB debugging) or sideload fails with `INSTALL_FAILED_USER_RESTRICTED`.

## Self-update (Tailscale)

The phone can install a newer APK from the **same bridge** you already pair with. In-place update (pairing stays). Android will still show a system confirm; silent install is not possible.

1. Build the APK on the host (`./gradlew :app:assembleDebug`). Bump `versionCode` in `app/build.gradle.kts` for each drop.
2. Set `apk = "…/app-debug.apk"` in `grokback-bridge.toml` (Gradle writes `output-metadata.json` next to the APK). Override with `apk_version_code` / `apk_version_name` if you copied the APK away from that metadata.

3. On the phone: **settings → check → install**. First time, allow **Install unknown apps** for Grokback (Xiaomi: also that toggle, not only Install via USB).

```
GET /v1/app/latest   # { available, versionCode, versionName, sha256, size }
GET /v1/app/apk
```

Same `Authorization: Bearer` as the rest of the bridge. Restart the bridge after replacing the APK so it re-reads metadata.

## Settings

From the session list: **settings**.

- **autoscroll** — follow new output (default on). Scroll up to pause; **↓ latest** resumes.

## Fake agent (no grok binary)

```bash
python3 fake-acp/server.py --bind 0.0.0.0:2419 --secret devsecret-change-me
```

Enough for pairing, a dummy transcript, and permission UI.

## Security

- Pairing secret and bridge token live in EncryptedSharedPreferences. They are never logged.
- Scope the listener to the tailnet. Serve, not Funnel.
- `always-approve` / yolo mode is a pairing checkbox and is dangerous; leave it off unless you mean it.
- The phone does not execute tools against the repo. Approvals go to the host agent.

## Repo

- [SPEC.md](SPEC.md) — product source of truth
- [AGENTS.md](AGENTS.md) — rules for coding agents working in this tree
- [CONTRIBUTING.md](CONTRIBUTING.md) — build and PR notes
- `app/` — Kotlin / Jetpack Compose
- `bridge/` — optional Rust helper
- `fake-acp/` — WebSocket fixture
- `docs/` — command map, manual test
- `branding/` — launcher source

## License

Apache-2.0. See [LICENSE](LICENSE).

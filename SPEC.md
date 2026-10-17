# Grokback — Mobile TUI Client for Grok Build

**Product name:** Grokback  
**Form:** Native Android app + optional host-side bridge  
**Primary transport:** Agent Client Protocol (ACP) over WebSocket  
**Visual language:** Terminal-dense, not chat-bubble  
**Audience of this document:** Grok Build (or any coding agent) implementing the project

This file is the source of truth. Implement in the order given under [Implementation Phases](#16-implementation-phases). Do not invent a ChatGPT-style UI. Do not replace ACP with SSH as the primary path.

---

## 0. One-sentence product

A native Android remote control for Grok Build sessions running on a host machine: list sessions, attach, stream a TUI-like scrollback, send prompts (including voice), approve tools, and preview **host artifacts by MIME** — without re-implementing the agent.

Hardware (KiCad), plots, docs, and builds are folders under the artifact index, not separate apps. Grok Build stays the brain; Grokback is the console.

---

## 1. Goals

1. Connect from a phone to Grok Build already running on a host (often under Herder or a long-lived `grok agent serve` process).
2. Show **all** relevant Grok sessions on that host (active + recent), not just one attached PTY.
3. Feel closer to the Grok Build TUI than to a consumer chat app, while remaining genuinely mobile-native (touch, voice, notifications, reconnect).
4. Keep the **forked Grok Build agent** as the source of truth. The phone is a client. Custom *agent/shell* behavior (tools, skills, hooks, shell slash commands) must work as-is. Custom *pager-only* TUI commands will not appear unless we re-expose them.
5. Support an in-app **artifact console**: the bridge indexes `~/agent-artifacts/local/artifacts/<kind>/` and the phone opens files by MIME (HTML, SVG, images, markdown). Any listed file can be **saved to the phone** (Downloads/Grokback) or shared. In-app PDF viewer is later; download is the v1 path. KiCad is one `kind`, not the product.
6. Pairing must be intentional and scoped. A phone must not become a full shell on the host by default.

## 2. Non-goals (v1)

- Running the Grok Build agent *on* the phone.
- Replacing the Grok Build **pager** (`xai-grok-pager`). A sibling Grokback desktop TUI (ratatui, same ACP + bridge) is specified in §7.7.
- Multi-user / team cloud product.
- Full VT100 / PTY emulation as the default UI (optional later “raw terminal” pane).
- Official xAI branding or claiming affiliation.
- iOS (architecture should not prevent it later).
- Implementing a new coding agent, MCP host, or model router.

---

## 3. Product principles

1. **The host agent is the brain.** The Android app never executes tools against the repo itself.
2. **TUI density, mobile affordances.** Monospace, compact transcript, visible status, slash palette. Big tap targets only where the TUI is painful on a phone (permissions, session switch, voice).
3. **Structured, not scraped.** Drive ACP events. Do not parse TUI ANSI as the primary data path.
4. **Reconnect is a feature.** Agent keeps running when the phone sleeps. The client reattaches.
5. **Approvals are first-class.** One-tap Approve / Deny / Always-this-session, with tool name, args, and paths visible.
6. **Fork awareness.** Document which slash commands are shell-side vs pager-side. Prefer shell-side / skills for anything that must work on mobile.
7. **Domain lives in skills, not in the app.** Firmware, CAD, sim, software — same ACP + artifact pipe. Do not fork a multi-agent desktop to get more viewers.

---

## 4. High-level architecture

```
┌─────────────────────────────────────────────┐
│ Grokback client (Android Compose or tui/)   │
│  ACP client  │ pairing store / tui.toml     │
└──────────────────┬──────────────────────┘
                       │ WSS / WS (ACP JSON-RPC)
                       │ optional Tailscale / tunnel
┌──────────────────────▼──────────────────────┐
│ Host                                        │
│  ┌─────────────┐    ┌─────────────────────┐ │
│  │ Bridge      │───▶│ grok agent serve    │ │
│  │ (session    │    │ (ACP WebSocket)     │ │
│  │  discovery, │    │ forked binary OK    │ │
│  │  pairing,   │    └─────────────────────┘ │
│  │  artifacts) │    ~/.grok/sessions/       │
│  └─────────────┘    Herder-managed procs    │
└─────────────────────────────────────────────┘
```

Two host modes:

| Mode | When | How |
|------|------|-----|
| **A. Direct serve** | Single always-on agent | Phone talks to `grok agent serve --bind … --secret …` |
| **B. Bridge** (preferred) | Multiple sessions, Herder, session listing, artifact HTTP | Small host daemon lists sessions, starts/attaches serve if needed, issues pairing tokens, serves artifact files |

MVP can ship Mode A (manual URL + secret) and a *thin* Mode B that only lists `~/.grok/sessions` + live processes.

Herder: treat as an opaque process supervisor. Do not require a Herder API in v1. Discover:

- `grok` / `xai-grok-pager` processes
- listening `grok agent serve` ports
- `~/.grok/sessions/` on disk

If a Herder API becomes available later, add an adapter. Do not block on it.

---

## 5. Tech stack

### Android

- Kotlin
- Jetpack Compose + Material 3 (dark-first; do not use default chat-bubble kits)
- Min SDK 26, target current stable
- OkHttp / Ktor client for WebSocket
- kotlinx.serialization for JSON-RPC
- DataStore for pairing + settings
- SpeechRecognizer (system) for v1 voice; swap later if quality is poor
- WebView (restricted) for HTML / SVG artifacts; `<img>` / Coil for rasters; `<pre>` for markdown/text
- Foreground service for reconnect + permission notifications
- Optional: accompanist / voyager for navigation

### Host bridge (optional but specified)

- Rust preferred (matches Grok Build / user stack)
- Crate name: `grokback-bridge`
- Listens on localhost or Tailscale IP
- Endpoints documented below
- Must not embed xAI credentials; uses the host’s existing `grok login`

### Protocol

- ACP JSON-RPC 2.0 ([agentclientprotocol.com](https://agentclientprotocol.com))
- Grok transports:
  - `grok agent serve --bind 127.0.0.1:2419 --secret <token>`
  - `grok agent stdio` only behind the bridge, never from the phone
- Extension methods: prefix `_` (ACP reserved)
- Custom metadata: `_meta` only; never add unknown top-level fields on spec types

---

## 6. Visual / UX language (“mobile TUI”)

### Do

- Dark background (`#0B0D10` or similar), muted green/amber/gray accents
- JetBrains Mono / Cascadia / Iosevka or a good system mono for:
  - tool output
  - diffs
  - code fences
  - status line
- Proportional font only for long assistant prose if readability requires it; default is mono
- Sticky session status bar: host name, cwd basename, session title, model, turn state (`idle` / `running` / `awaiting permission`)
- User lines: prefix `❯` or `>`
- Assistant: no bubble; flush-left blocks
- Tool calls: collapsed one-liners by default (`bash`, `edit`, `grep`) with expand
- Permission request: sticky bottom bar, not a tiny inline line

### Do not

- Rounded chat bubbles
- Large avatar
- “Typing…” cartoon indicators as the primary busy state — use a status-bar spinner / `⠋` style
- Card-heavy Material lists for the transcript
- Making the whole screen a WebView terminal

### Density

- Transcript padding tight (8–12 dp)
- Tool rows ~36–44 dp when collapsed
- Permission buttons ≥ 48 dp height
- Font size user-adjustable (default ~13–14 sp mono)

---

## 7. Screens

### 7.1 Pairing

- Field: host URL (`ws://` / `wss://`)
- Field: secret / pairing code
- Button: Scan QR (host bridge prints QR)
- After success: save named host (“desk”, “herder-box”)
- Show last-seen, Tailscale hint

### 7.2 Session list (home)

Columns / rows, not cards:

```
● manifold   /home/tim/src/manifold    2m   running   perm?
○ astrotech  ~/work/astrotech          1h   idle
○ go2-sdk    ~/src/unitree             3d   ended
```

- Filter: active / recent / this cwd
- Search: title + prompt snippet
- Pull to refresh
- FAB or bottom action: **New session** (asks for cwd; cwd picker from bridge known projects or free-text path)
- Swipe: pin, rename (if ACP/bridge supports), export later

### 7.3 Session (main)

Layout top → bottom:

1. Status bar
2. Transcript (majority)
3. Optional permission strip (only when pending)
4. Composer:
   - text field
   - `/` opens command palette
   - `@` pins a host MCP connector from `~/.grok/config.toml` into the next prompt (tools still run on the host)
   - mic button
   - send

Tabs or pager on this screen (secondary):

- **Transcript** (default)
- **Plan** (if session has an ACP plan update)
- **Info** (session id, cwd, model, permission mode)

**Artifacts** is host-global chrome, not a session tab. Open it from the status bar (`art`, next to `set` / `list`). Tap `art` again to return to the transcript.

### 7.4 Command palette

Triggered by `/` in composer or a dedicated key/button.

Sources, in order:

1. ACP `AvailableCommand` advertised by the agent (skills + **shell** builtins)
2. Client-local commands that map to ACP (`cancel turn`, `new session`, `compact` if available)
3. Explicitly documented pager-only commands from the user’s fork — **disabled by default** with a note “TUI-only unless ported to shell/skills”

Do not fake TUI pager commands that the agent cannot execute.

### 7.5 Permission

Show:

- Tool name
- Short arg summary (command, file path, URL)
- Expand for full JSON/raw input
- Actions: **Allow once** · **Deny** · **Always this session** (if the agent’s permission options include an equivalent)

Never auto-approve in the client unless the user set a client-side policy *and* the agent is also in a matching mode.

### 7.6 Artifacts

The phone is a **MIME viewer**, not a CAD tool. Open the console from the session status bar (`art`, beside `set` / `list`). Group the list by **kind** (first path segment under the index root), not by file extension.

Default kinds (create empty dirs on the host if missing):

| Kind | Typical files |
|------|----------------|
| `kicad/` | schematic/PCB SVG+HTML |
| `plots/` | charts, sim, PNG |
| `docs/` | HTML/MD reports |
| `builds/` | APK notes, logs, small previewable outputs (not huge binaries) |

Preview by MIME:

| MIME | UI |
|------|-----|
| `text/html` | in-app WebView |
| `image/svg+xml` | WebView or `<img>` |
| `image/png` `image/jpeg` `image/gif` `image/webp` | image |
| `text/markdown` `text/plain` | `<pre>` |
| `application/pdf` | no in-app viewer yet; **save** to `Downloads/Grokback` or **share** / open in a PDF app |

Rules:

- JS allowed only for the local artifact origin
- No `file://` across the disk — `GET /v1/artifacts/{urlencoded-path}` with the pairing token
- Unknown MIME: show path + mime, do not crash
- Save / share on every artifact (list row + preview). Save writes `Downloads/Grokback/<filename>` via MediaStore; share uses FileProvider. Tap the status line to open the saved file.

### 7.7 Desktop TUI

Crate `scrollback/tui`, binary **`grokback`**. Same ACP WebSocket + grokback-bridge HTTP as the phone. Same screens, chrome, and GrokNight palette. Not a fork of `xai-grok-pager`.

- Loopback auto-pair from `~/.grok/bridge.token` + `GROK_AGENT_SECRET` (or bridge TOML). Remote: paste the same QR JSON the phone scans.
- Always send `X-Grokback-Surface: desktop` (live cap 16).
- `clientInfo.name = grokback-tui`.
- Composer is modal (`i` insert, `Esc` normal) so status-bar keys do not type into the prompt.
- Voice: host Whisper (`arecord` → `/v1/speech/transcribe`) and host Piper (`/v1/speech/speak` → `aplay`). Same Settings labels as the phone (speak, listen after speak, host whisper, host piper). `v` listen, `V` speak last. Artifacts: text in-pane; `w` saves to `~/Downloads/Grokback`; other MIME via `xdg-open`.
- Do not restart `grok-agent.service` to ship the TUI. The bridge binary path stays `bridge/target/release/` (TUI is a separate crate, not a Cargo workspace member that would move the bridge artifact).

See `tui/PARITY.md` and `tui/README.md`.

---

## 8. ACP client behavior

Follow ACP v1 (and accept v2 extras if the agent speaks them). Typical flow:

1. Connect WebSocket
2. Authenticate with serve secret (Grok-specific handshake as implemented by `grok agent serve`)
3. `initialize` — send client capabilities; store agent capabilities
4. `authenticate` if the agent requires it (host login should already exist)
5. `session/new` **or** `session/load` with session id
6. Subscribe to `session/update`
7. `session/prompt` with content blocks
8. Handle permission requests from agent → user → response
9. `session/cancel` on stop

### 8.1 Updates to render

| ACP update | UI |
|------------|-----|
| agent message chunk (text) | append to assistant block |
| thought / reasoning chunk | collapsed “think” region, off by default or dim |
| tool call | collapsed row; status pending/running/done |
| tool call update | stream output into expanded region, cap height |
| plan | Plan tab + compact banner |
| mode changed | status bar |
| available commands | refresh palette |

### 8.2 Prompt content

v1.1: text plus attachments. Images (jpeg/png/webp/gif, ≤3 MiB) go as ACP `image` content blocks. Larger images, video, and other files are `POST /v1/uploads` onto `~/life/inbox/` and referenced as `resource_link` plus a host path in the text block.

Voice → text goes into the same composer; user edits before send unless they enabled “auto-send on final speech result”.

### 8.3 Sessions

- New: `session/new` with `cwd`
- Resume: `session/load` / Grok resume semantics with the session id from disk
- Listing is **not** fully standardized in ACP. Use the bridge (see §9). Fallback: user pastes session id.

### 8.4 Extensibility (use later, design now)

Safe extension patterns:

- `_meta.grokback.artifact = { path, mime, title, kind }`
- custom methods `_grokback/sessions.list`, `_grokback/artifact.fetch` **only if we control the bridge**; do not require Grok upstream to implement them
- ignore unknown enum variants (forward compatible)

Preview must work **without** Grok protocol changes: the bridge indexes the artifact root by kind + MIME; the client may also harvest tool write paths as a fallback.

---

## 9. Host bridge API (Mode B)

Rust service, default bind `127.0.0.1:7429`.

Auth: bearer pairing token from QR. TLS optional when used only on Tailscale.

```
GET  /v1/health
GET  /v1/sessions                 # disk + live merge
POST /v1/sessions                 # { cwd } → ensure agent + session/new
POST /v1/sessions/{id}/attach    # returns { wsUrl, secret } or multiplexes ACP
GET  /v1/sessions/{id}
GET  /v1/artifacts?session=…     # host-global flat list (kind, relative, mime); not cwd-scoped
GET  /v1/artifacts/index         # { root, kinds: [{name, count}], files: [...] }
GET  /v1/artifacts/{id}          # file bytes (path urlencoded; must be under the index root)
GET  /v1/pairing/qr
POST /v1/pairing/approve
```

### Session object

```json
{
  "id": "uuid",
  "title": "Fix auth middleware",
  "cwd": "/home/tim/src/manifold",
  "status": "running|idle|ended|unknown",
  "updatedAt": "2026-08-18T18:00:00Z",
  "hasPendingPermission": false,
  "model": "grok-build",
  "pid": 4412,
  "serveUrl": "ws://100.x.x.x:2419"
}
```

Discovery algorithm:

1. Parse `~/.grok/sessions/` (and `GROK_HOME` if set).
2. `grok sessions list` if available (cwd-scoped — may need to run per known project or use search).
3. Scan processes named `grok` / `xai-grok-pager` for `--cwd` / listen ports.
4. Merge by session id; live beats disk for status.

Do not upload session transcripts off-box.

### Artifact index (domain-agnostic)

The index is **host-global**, not per workstream or session cwd. `docs/cv-lane1/` PDFs are visible from Home the same as from a project chip. Grouping is by kind folder (`kicad/`, `docs/`, …). Do not filter the list by cwd basename.

Default root, if `GROKBACK_ARTIFACTS_ROOT` / `artifacts_root` is unset:

1. `~/agent-artifacts/local/artifacts` when that directory exists
2. else `~/agent-artifacts`

Layout:

```
~/agent-artifacts/local/artifacts/
  kicad/     # KiCad SVG/HTML (scripts/publish_preview.sh)
  plots/
  docs/
  builds/
```

`kind` is the first path segment under the root. The bridge mkdir’s the four default kinds on startup. Do not treat HTML as a privileged format — it is one MIME. Do not skip a directory named `builds` (that is a kind, not a toolchain `build/`).

Each list row:

```json
{
  "path": "/home/you/agent-artifacts/local/artifacts/kicad/usb_ldo_led/usb_ldo_led-sch.html",
  "relative": "kicad/usb_ldo_led/usb_ldo_led-sch.html",
  "kind": "kicad",
  "mime": "text/html",
  "title": "usb_ldo_led-sch.html",
  "sessionId": "…"
}
```

---

## 10. Pairing and security

1. Host generates a high-entropy secret (or `GROK_AGENT_SECRET`).
2. QR contains `{ url, secret, hostName, protoVersion }`.
3. Phone stores secrets in EncryptedSharedPreferences / Android Keystore.
4. Prefer Tailscale / private network. If exposing beyond LAN, require WSS and a tunnel the user sets up; do not ship an open relay.
5. Phone is an ACP client, not an SSH user, in the default path.
6. Optional later: SSH fallback as a *power-user pane*, clearly labeled, disabled by default.
7. Certificate / token rotation: “Forget host” wipes local secret.

Threat model: stolen phone. Mitigations: OS biometric unlock for the app (optional setting), short-lived pairing if we implement refresh, no full shell.

---

## 11. Voice

v1:

- Hold-to-talk or tap-to-toggle on composer
- Android SpeechRecognizer, language = system
- Partial results shown in composer
- Commands (optional, settings): if the final transcript is exactly `approve` / `deny` / `cancel` while a permission is pending, fire that action
- No always-on mic

Do not send audio to the Grok Voice API in v1 unless we add it as an explicit experiment. This app is a *control surface* for the coding agent, not a voice companion.

---

## 12. Fork / TUI command policy

Grok Build split:

| Kind | Where | On Grokback |
|------|--------|----------------|
| Shell builtins | `xai-grok-shell` | Yes, via ACP AvailableCommand / prompt |
| Skills (`SKILL.md`) | agent discovery | Yes, as `/name` |
| Pager builtins | `xai-grok-pager` | No, unless reimplemented in the Android client or moved to shell/skills |
| Keybindings, themes, pager.toml | TUI only | Re-theme in Compose; do not read pager.toml in v1 |

When implementing the app, add `docs/COMMAND-MAP.md` listing every `/` command from the user’s fork and tagging `shell | skill | pager | client`.

If a command is important on mobile (`/compact`, `/resume`, `/fork`, `/always-approve`, `/model`), verify it is agent-side. If it is pager-only, port it to a skill or shell path in the fork *first*, then the phone inherits it.

---

## 13. Notifications and lifecycle

- Foreground service while a session is `running` or `awaiting permission`
- Notification: “Grok wants to run `bash`” with Approve/Deny actions if possible; otherwise tap-to-open
- Exponential backoff reconnect
- Do not kill the host agent on client disconnect
- Queue one outbound prompt if send is tapped offline; fail clearly if still down

---

## 14. Data models (Android)

Keep a small domain layer independent of ACP JSON.

```
Host(id, name, wsBaseUrl, createdAt)
SessionRef(id, hostId, title, cwd, status, updatedAt, pendingPerm)
TranscriptItem(id, sessionId, kind, createdAt, payload)
  kind: User | Assistant | Thought | Tool | Permission | System
Artifact(id, sessionId, path, mime, title, kind)
```

Persistence: session list cache + last transcript window (e.g. 2k items) so rotate/reopen is instant. Authoritative history remains on the host.

---

## 15. MVP vs later

### MVP (ship this first)

- Pair via URL + secret (QR nice-to-have)
- Session list from bridge **or** manual “attach to serve + load id”
- Grokback rendering for text + tool rows
- Prompt send + cancel
- Permission bar
- Reconnect
- Dark TUI theme
- Voice → composer
- Settings: font size, always-approve *client display* only if agent mode matches

### v1.1

- Host bridge with full session merge
- Artifacts from the status bar (`art`), host-global, grouped by kind; preview by MIME (HTML/SVG/image/markdown); save/share to the phone
- Command palette from AvailableCommand
- Multi-host
- Permission notifications

### Later

- Plan tab polish
- Diff viewer
- SSH/mosh escape hatch
- iOS
- Custom `_meta` artifact channel
- PDF in-app viewer; Gerber/STEP only if still wanted in-app (prefer host skills + SVG/HTML)
- Forked pager commands ported to skills

---

## 16. Implementation phases

Work in this order. Each phase must be runnable.

### Phase 0 — Repo

- Android Gradle project `app/`
- Optional `bridge/` Rust crate
- This SPEC.md, AGENTS.md, README.md
- `.gitignore`

### Phase 1 — ACP skeleton (no fancy UI)

- WebSocket JSON-RPC client
- `initialize` against a local `grok agent serve`
- Create session, send “Say hi”, print updates to logcat / a dumb Text column

### Phase 2 — Mobile TUI chrome

- Status bar + scrollback renderer + composer
- Tool row collapse
- Theme

### Phase 3 — Permissions + cancel

### Phase 4 — Session list (bridge or `grok sessions` helper)

### Phase 5 — Voice + reconnect service

### Phase 6 — Artifacts

### Phase 7 — Palette, polish, biometric lock

Do not start Phase 6 before 3 works. Approvals are more important than HTML preview.

---

## 17. Acceptance criteria (MVP)

- [ ] From a phone on the same Tailscale/LAN, attach to `grok agent serve` on the host
- [ ] Send a prompt and see streamed assistant text
- [ ] See a tool call as a collapsed row, expand to output
- [ ] When the agent asks permission, Approve/Deny works without typing
- [ ] Killing the app and reopening reattaches; host agent still running
- [ ] UI is recognizably TUI-like (mono, dense, no chat bubbles)
- [ ] Speech inserts into the composer
- [ ] Secrets never logged

---

## 18. Testing

- Fake ACP server (fixture JSON-RPC) for UI tests
- One integration test: spawn `grok agent serve` if the binary is present; skip otherwise
- Manual script in `docs/MANUAL-TEST.md`:
  1. `grok agent serve --bind 0.0.0.0:2419 --secret devsecret`
  2. Pair
  3. Prompt: list files in cwd
  4. Deny then allow a tool
  5. Background the app, send another prompt from a second client if available

---

## 19. Repo layout (target)

```
grokback/
  SPEC.md
  AGENTS.md
  README.md
  app/                    # Android
    src/main/java/dev/grokback/
      acp/
      ui/
      data/
      voice/
      pairing/
  bridge/                 # optional Rust
    src/main.rs
  docs/
    COMMAND-MAP.md
    MANUAL-TEST.md
```

Package name: `dev.grokback.app` (changeable).

---

## 20. Implementation notes for Grok Build

When generating code:

- Prefer small files and explicit types over a 2k-line Activity.
- The ACP client must be cancel-safe and never block the main thread.
- Render streaming tokens in batches (16–32 ms) so the UI does not jank.
- Treat unknown `session/update` variants as ignored, not crashes.
- Default permission mode in the *client* is Ask. Do not pass `--always-approve` unless the user enables a dangerous setting.
- Comments: only where the protocol is surprising.
- Do not add analytics, crash-lytics, or network calls except to the paired host.

If a choice is unspecified, pick the option that stays closer to the TUI and to ACP, not the option that looks like a social chat app.

# grokback-bridge

Rust helper (SPEC §9). Lists `~/.grok/sessions`, returns attach info, indexes preview files under `~/agent-artifacts/local/artifacts` (kinds `kicad/`, `plots/`, `docs/`, `builds/`; override `--artifacts-root`).

Copy [grokback-bridge.toml.example](grokback-bridge.toml.example) to `grokback-bridge.toml` (gitignored) and fill secrets. Then:

```bash
./target/release/grokback-bridge
# or: grokback-bridge /path/to/grokback-bridge.toml
# or: GROKBACK_BRIDGE_CONFIG=... grokback-bridge
```

Flags and env still override the file (`GROK_AGENT_SECRET`, `--apk`, …).

```bash
cargo run --release -- --bind 0.0.0.0:7429
```

Bearer token is printed once at startup (`GROKBACK_BRIDGE_TOKEN` to set it).

```
GET  /v1/health
GET  /v1/sessions                # deprecated debug list of ACP sessions
POST /v1/sessions/{id}/attach
GET  /v1/workstreams             # live workstream views (home first)
POST /v1/workstreams             # create parallel (body { cwd, name? })
GET  /v1/workstreams/home
POST /v1/workstreams/home/bootstrap   # idempotent; optional { cwd }
GET  /v1/workstreams/{id}
PATCH /v1/workstreams/{id}       # { acpSessionId?, name?, topicId?, topicLabel? }
POST /v1/workstreams/{id}/attach
POST /v1/workstreams/{id}/parallel
POST /v1/workstreams/{id}/archive
POST /v1/workstreams/{id}/heartbeat   # { status: idle|running }
GET  /v1/workstreams/{id}/updates     # jsonl for bound ACP id; empty if unbound
GET  /v1/archives                    # WalkDir titles of ~/.grok/sessions
GET  /v1/knowledge/search            # ?q=&cwd=  topics + inbox (8 KiB retrieval elsewhere)
GET  /v1/knowledge/topics            # ?cwd=
GET  /v1/knowledge/window            # ?q=&cwd=&topicId=  classify + capped block
POST /v1/uploads                     # raw body + X-Filename → ~/life/inbox (64MiB)
GET  /v1/mcp                         # MCP servers from ~/.grok/config.toml
GET/POST /v1/bots                    # named bots (roster includes parked)
POST /v1/workstreams/{id}/activate
GET/POST /v1/workstreams/{id}/routines
GET  /v1/routines/due
POST /v1/routines/{id}/claim|complete|pause
GET  /v1/artifacts?session=<id>   # files with kind, relative, mime
GET  /v1/artifacts/index          # { root, kinds[], files[] }
GET  /v1/artifacts/{urlencoded-path}  # only if the path is under that root
GET  /v1/sessions/{id}/updates?after=<byte|-1>   # tail updates.jsonl (live TUI follow)
GET  /v1/app/latest              # { available, versionCode, versionName, sha256, size }
GET  /v1/app/apk                 # application/vnd.android.package-archive
```

Workstream records live in `$GROK_HOME/workstreams/` (`index.json` + `{id}.json`). Home id is the literal `home`. Live cap is 8 (16 if `X-Grokback-Surface: desktop`). The desktop TUI (`scrollback/tui`, binary `grokback`) always sends that header. Bootstrap cwd: body → existing live home (ignored if already live) → `GROKBACK_HOME_CWD` → `~/life` if that dir exists → `$HOME`. The phone still drives ACP `session/new` / `session/resume`; attach JSON uses `id` = workstream id and `acpSessionId` = ACP id.

Set `apk` in the TOML (or `--apk` / `GROKBACK_APK`) so the phone can self-update over the same Tailscale URL. Config search order: `--config` / positional / `GROKBACK_BRIDGE_CONFIG` / `./grokback-bridge.toml` / `./bridge/grokback-bridge.toml` / `~/.grok/grokback-bridge.toml`.

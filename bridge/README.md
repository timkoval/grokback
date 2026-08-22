# grokback-bridge

Rust helper (SPEC §9). Lists `~/.grok/sessions`, returns attach info, serves preview files under `~/agent-artifacts` (override `--artifacts-root`).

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
GET  /v1/sessions
POST /v1/sessions/{id}/attach
GET  /v1/artifacts?session=<id>   # html/svg/images under ~/agent-artifacts
GET  /v1/artifacts/{urlencoded-path}  # only if the path is under that root
GET  /v1/sessions/{id}/updates?after=<byte|-1>   # tail updates.jsonl (live TUI follow)
GET  /v1/app/latest              # { available, versionCode, versionName, sha256, size }
GET  /v1/app/apk                 # application/vnd.android.package-archive
```

Set `apk` in the TOML (or `--apk` / `GROKBACK_APK`) so the phone can self-update over the same Tailscale URL. Config search order: `--config` / positional / `GROKBACK_BRIDGE_CONFIG` / `./grokback-bridge.toml` / `./bridge/grokback-bridge.toml` / `~/.grok/grokback-bridge.toml`.

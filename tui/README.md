# grokback (desktop TUI)

Ratatui client for the same ACP + grokback-bridge console as the Android app.
Not the Grok Build pager.

```
cd tui
cargo run --release
# or: cargo run -- --smoke   # initialize + print agent name
```

Loopback auto-pair reads `~/.grok/bridge.token` and `GROK_AGENT_SECRET` (or `agent_secret` in `grokback-bridge.toml`). Config: `~/.config/grokback/tui.toml` (mode 0600).

`i` insert, `Esc` normal, `?` keys, `q` `q` quit. `v` listen, `V` speak last, `-`/`+` density, `@` MCP. See [PARITY.md](PARITY.md).

Do not `systemctl --user restart grok-agent.service` to ship this crate.

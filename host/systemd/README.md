# Grokback host systemd (user)

Two processes, one restart handle:

```
systemctl --user restart grokback.target
```

| Unit | Process |
|---|---|
| `grok-agent.service` | `grok agent serve --bind 0.0.0.0:2419` |
| `grokback-bridge.service` | `grokback-bridge` (release binary + toml) |
| `grokback.target` | wants both; `PartOf=` so restarting the target restarts both |

Secrets: `~/.config/grokback/env` (`GROK_AGENT_SECRET`). Units in this directory are installed as symlinks from `~/.config/systemd/user/`.

Linger is on so the target survives logout.

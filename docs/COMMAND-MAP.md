# Command map (fork → Grokback)

Fill this from the forked Grok Build `/help` and `04-slash-commands.md`.

| Command | Source | Mobile? | Notes |
|---------|--------|---------|-------|
| `/compact` | shell | yes if advertised | send as prompt text |
| `/resume` | pager picker | **client** | load session id on pair screen |
| `/new` | mixed | **client** | sessions mode: back to list + `session/new`. workstreams mode: switch-project (new home cwd) |
| `/parallel` | client | **client** | workstreams: new live chip, same cwd |
| `/project` | client | **client** | workstreams: archive live chips, bootstrap new home cwd |
| `/fork` | shell | later | |
| `/always-approve` | shell/pager | settings checkbox | `_meta.yoloMode` on `session/new` |
| `/model` | shell | later | |
| `/cancel` | — | **client** | stop button / palette → `session/cancel` |
| `/sessions` | pager | **client** | workstreams: archives sheet. sessions mode: list |
| `/archives` | client | **client** | search host `~/.grok/sessions` titles |
| `/knowledge` | client | **client** | browse topics + inbox (not chat dumps) |
| `/topic` | client | **client** | `/topic slug` pin retrieval topic |
| `/life` | client | **client** | switch-project to `~/life` (daily Grok home) |
| `/bot` | client | **client** | `/bot Name \| job` — named persistent bot |
| `/bots` | client | **client** | bot roster (live + parked) |
| `/loop` | client | **client** | `/loop 1d prompt` — durable host routine |
| `/mcp` | client | **client** | pin host MCP from `~/.grok/config.toml` (`@` in composer) |
| advertised `/name` | shell/skill | palette | ACP `available_commands_update` |
| custom fork commands | pager | no | port to skill first |

Tag every custom TUI command you added:

- `shell` — works over ACP
- `skill` — works as `/name` if advertised
- `pager` — TUI only; port or drop
- `client` — implemented in Grokback

# Command map (fork → Grokback)

Fill this from the forked Grok Build `/help` and `04-slash-commands.md`.

| Command | Source | Mobile? | TUI | Notes |
|---------|--------|---------|-----|-------|
| `/compact` | shell | yes if advertised | palette if advertised | send as prompt text |
| `/resume` | pager picker | **client** | pairing fields | load session id on pair screen |
| `/new` | mixed | **client** | `/new` home cwd | sessions mode: back to list + `session/new`. workstreams mode: switch-project (new home cwd) |
| `/parallel` | client | **client** | `p` / `/parallel` | workstreams: new live chip, same cwd |
| `/project` | client | **client** | `/project` home cwd | workstreams: archive live chips, bootstrap new home cwd |
| `/fork` | shell | later | later | |
| `/always-approve` | shell/pager | pairing checkbox | pairing | `_meta.yoloMode` on `session/new` |
| `/model` | shell | later | later | |
| `/cancel` | — | **client** | `Ctrl-c` | `session/cancel` |
| `/sessions` | pager | **client** | `l` | workstreams: archives |
| `/archives` | client | **client** | `l` / `/archives` | search host `~/.grok/sessions` titles |
| `/knowledge` | client | **client** | `/knowledge` | topics + inbox |
| `/topic` | client | **client** | `/topic slug` | `/topic slug` pin retrieval topic |
| `/life` | client | **client** | `/life` | switch-project to `~/life` |
| `/bot` | client | **client** | `b` / `/bot Name \| job` | named persistent bot |
| `/bots` | client | **client** | `B` | bot roster |
| `/loop` | client | **client** | `/loop 1d prompt` | durable host routine |
| `/mcp` | client | **client** | `/mcp` `@` | pin host MCP |
| `/settings` | client | **set** | `s` | |
| `/help` | client | — | `?` | TUI keys |
| advertised `/name` | shell/skill | palette | ACP `available_commands_update` |
| custom fork commands | pager | no | port to skill first |

Tag every custom TUI command you added:

- `shell` — works over ACP
- `skill` — works as `/name` if advertised
- `pager` — TUI only; port or drop
- `client` — implemented in Grokback

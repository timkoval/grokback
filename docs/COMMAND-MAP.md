# Command map (fork → Grokback)

Fill this from the forked Grok Build `/help` and `04-slash-commands.md`.

| Command | Source | Mobile? | Notes |
|---------|--------|---------|-------|
| `/compact` | shell | yes if advertised | send as prompt text |
| `/resume` | pager picker | **client** | load session id on pair screen |
| `/new` | mixed | **client** | empty load-id → `session/new` |
| `/fork` | shell | later | |
| `/always-approve` | shell/pager | settings checkbox | `_meta.yoloMode` on `session/new` |
| `/model` | shell | later | |
| `/sessions` | pager | later | bridge in Phase 4 |
| `/cancel` | — | **client** | stop button / palette → `session/cancel` |
| `/sessions` | pager | **client** | home session list |
| advertised `/name` | shell/skill | palette | ACP `available_commands_update` |
| custom fork commands | pager | no | port to skill first |

Tag every custom TUI command you added:

- `shell` — works over ACP
- `skill` — works as `/name` if advertised
- `pager` — TUI only; port or drop
- `client` — implemented in Grokback

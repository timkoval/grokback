# Grokback TUI ↔ phone parity

Living checklist against `SessionViewModel` public API and session chrome.
`clientInfo.name = grokback-tui`. Live cap **16** (`X-Grokback-Surface: desktop`).

| Phone | TUI v1 |
|---|---|
| Pairing + QR | Pairing fields, paste; loopback auto-pair. No camera. |
| WorkstreamHomeGate | bootstrap home on start |
| Session status `● host cwd verb` + `- + art set list` | same; `-`/`+` density (13–22, persist) |
| Chips `○ home +p +b bots` | chips; `1-9` `[` `]` `p` `b` `B` |
| Tabs transcript/plan/info; art chrome | `t` `P` `I` `a` |
| Transcript user/assistant/sys; no live tool cards | same |
| Permission bar | `y` `n` `A` |
| Plan approval / ask_user_question | `y`/`c`/`A` and digit pick |
| Composer `/` `@` send | insert `i`; `/` palette; `@` MCP pin |
| Settings | `s` j/k space persist `tui.toml` |
| Archives / Bots / Knowledge | `l` / `B` / `/knowledge` — search, enter open/pin |
| Artifacts host-global; save/share | list; text in plan pane; `w` → `~/Downloads/Grokback`; `xdg-open` else |
| Voice / listen-after-speak | host Whisper/Piper; `v` / `V`; listen-after-speak |
| APK update | n/a |
| `session/resume` + jsonl before resume | yes |
| unknown session prompt retry | yes |
| Filter updates by focused sessionId | yes |
| Heartbeat 5s | yes |
| Biometric | n/a |

## SessionViewModel public funs

| fun | TUI |
|---|---|
| send | Enter in insert |
| cancelTurn | Ctrl-c |
| decidePermission | y/n/A |
| decidePlan / answerQuestion | y/c/A and digits |
| focusWorkstream / cycle | 1-9 [ ] |
| startParallel | p / `/parallel` |
| openSettings | s |
| openArchives | l |
| openBots | B |
| openKnowledge | `/knowledge` |
| onTab | t P I a |
| speakItem / voice | `V` / `v`; auto-speak on turn if Settings speak on |
| pinMcp | `@` / `/mcp` |
| startBot | `/bot Name \| job` |
| setTopic | `/topic slug` |
| createRoutine | `/loop 1d prompt` |
| switchProject | `/project` `/new` `/life` |
| saveArtifact | `w` on art tab |
| onFont | `-` `+` |

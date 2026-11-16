# Manual test (MVP)

## Host

```bash
export GROK_AGENT_SECRET=devsecret-change-me
# Do not pass --always-approve — permission UI needs Ask mode.
grok agent serve --bind 0.0.0.0:2419 --secret "$GROK_AGENT_SECRET"
```

## Phone

1. Pair by QR, or paste `wss://<magicdns>.ts.net:8443/ws` + secret. The app appends `/ws` if you omit it. `*.ts.net` uses `wss`.
2. New session with a real project `cwd`.
3. Prompt: `Explain this repo in 5 bullets.`
4. Prompt that requires a tool: `Run ls -la in the cwd.`
5. Deny once, then allow.
6. Background the app; confirm reconnect.
7. Dictate a short prompt with the mic.
8. Type `/` and pick a palette command.
9. Background the app; confirm the foreground notification; reopen and confirm reattach.
10. Optional: run `grokback-bridge`, pair with bridge URL+token, confirm session list from `~/.grok/sessions`.
11. From a session, tap **art** in the status bar (next to **set** / **list**) — not a transcript/plan/info tab. The full host index is listed, grouped by kind, from any workstream. `docs/cv-lane1/*.pdf` must be visible. Preview by MIME. Tap **save** on a PDF and confirm it appears in `Downloads/Grokback`; **share** opens the system sheet. Tap **art** again to return to the transcript.
12. Optional self-update: host a newer `versionCode` APK with `grokback-bridge --apk …`. SETTINGS shows **app** at the top (scroll if needed). Tap **check**, then **install**. On the session, green `update  ·  tap to install` or status `upd` also installs. Pairing must survive.
13. Narrow / Z Flip inner: session status is **one** row (`● host cwd verb` then `- + art set list`). Chips still scroll. `art` / `set` / `list` / density still work.
14. Flip **cover** (FlexWindow): session is chips + last lines + mic/type (no tabs). Unfold restores inner chrome. Half-open: hinge gap between transcript and composer. Cover widget **Grokback last reply** shows the last assistant line; tap opens the app.

## Fail if

- Chat bubbles
- Secret printed in logcat
- Agent dies when the app is swiped away
- Permission requires typing `y` in a fake terminal

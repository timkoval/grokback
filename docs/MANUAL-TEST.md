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
11. Open Artifacts tab: files under `~/agent-artifacts/local/artifacts/kicad/` (or plots/docs/builds) grouped by kind, preview by MIME.
12. Optional self-update: host a newer `versionCode` APK with `grokback-bridge --apk …`, open settings, install. Pairing must survive.

## Fail if

- Chat bubbles
- Secret printed in logcat
- Agent dies when the app is swiped away
- Permission requires typing `y` in a fake terminal

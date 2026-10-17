# Grokback

Unofficial native Android ACP client for Grok Build. Read `SPEC.md` before writing code. Package `dev.grokback.app`.

## Mission

Build a **mobile TUI** remote control for Grok Build sessions on a host machine. The phone is an ACP client. The host agent is the brain. Artifacts are indexed by kind + MIME (`kicad/`, `plots/`, `docs/`, `builds/`) — Grokback is an engineering console, not a KiCad app.

## Hard rules

- Do not design a chat-bubble UI.
- Do not make SSH the primary transport.
- Do not run the coding agent on-device.
- Do not auto-approve tools unless the user explicitly enables it.
- Do not crash on unknown ACP fields or update variants.
- Do not log pairing secrets or `GROK_AGENT_SECRET`.
- Prefer Kotlin + Jetpack Compose for `app/`.
- Prefer Rust for `bridge/` and `tui/` (binary `grokback`). Do not fold the TUI into `grokback-bridge` or `grok-agent.service`.
- Implement `SPEC.md` phases in order. Finish Phase 1 before visual polish beyond a working transcript.

## Architecture reminder

- TUI customizations in `xai-grok-pager` do **not** appear over ACP.
- Shell builtins, skills, hooks, tools **do**.
- Session listing is a bridge concern; ACP does not standardize a global session directory.

## When unsure

Choose: denser UI, structured ACP, smaller scope. Update `SPEC.md` if you change a decision.

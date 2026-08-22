# Contributing

Unofficial project. Read [SPEC.md](SPEC.md) and [AGENTS.md](AGENTS.md) before large changes.

## Layout

- `app/` Kotlin + Compose ACP client (`dev.grokback.app`)
- `bridge/` Rust axum helper (session list, artifacts, pairing QR)
- `fake-acp/` Python WebSocket fixture

The host Grok agent is not in this repo.

## Android

JDK 17+, Android SDK in `local.properties` (gitignored).

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Do not commit `local.properties`, APKs, keystores, or pairing secrets.

## Bridge

```bash
cargo test --manifest-path bridge/Cargo.toml
cargo run --manifest-path bridge/Cargo.toml --release -- --bind 127.0.0.1:7429
```

## Product rules (do not regress)

- No chat-bubble UI
- ACP over WebSocket is the primary transport, not SSH
- Agent stays on the host
- Unknown ACP update variants must be ignored, not crash
- Never log `GROK_AGENT_SECRET`, bridge tokens, or `Authorization` headers
- Extension methods on the wire are `_`-prefixed (`_x.ai/session/info`)

## Pairing protocol

QR JSON version field is `"grokback": 1`. Parsers still accept `"scrollback": 1`.

URI form `grokback:?ws=…&secret=…` is also accepted (`scrollback:` too).

package dev.grokback.app.acp

object SecretLog {
    private val authorization = Regex("""(?i)authorization\s*:\s*.+""")
    private val bearer = Regex("""(?i)bearer\s+\S+""")
    private val labeled = Regex(
        """(?i)((?:server-key|secret|GROK_AGENT_SECRET)\s*[:=]\s*)\S+""",
    )

    fun redact(message: String): String =
        labeled.replace(
            bearer.replace(
                authorization.replace(message, "Authorization: <redacted>"),
                "Bearer <redacted>",
            ),
            "$1<redacted>",
        )
}

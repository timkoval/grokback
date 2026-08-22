package dev.grokback.app.acp

/**
 * Grok `agent serve` listens on `/ws`, not `/`.
 * Accept host:port, http(s)://, ws(s)://, or a full /ws URL.
 * MagicDNS (`*.ts.net`) defaults to wss — Tailscale Serve is TLS.
 */
object WsUrl {
    fun normalize(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return s
        s = when {
            s.startsWith("https://") -> "wss://" + s.removePrefix("https://")
            s.startsWith("http://") -> "ws://" + s.removePrefix("http://")
            s.startsWith("ws://") || s.startsWith("wss://") -> s
            looksLikeTailscale(s) -> "wss://$s"
            else -> "ws://$s"
        }
        val noTrailing = s.trimEnd('/')
        return if (noTrailing.endsWith("/ws")) noTrailing else "$noTrailing/ws"
    }

    private fun looksLikeTailscale(hostPort: String): Boolean {
        val host = hostPort.substringBefore('/')
            .substringBefore(']')
            .substringAfter('[')
            .substringBefore(':')
            .lowercase()
        return host.endsWith(".ts.net")
    }
}

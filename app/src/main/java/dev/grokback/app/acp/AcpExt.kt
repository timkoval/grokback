package dev.grokback.app.acp

/**
 * ACP custom methods are `_`-prefixed on the wire.
 * `ExtRequest::new("x.ai/session/info")` is sent as `_x.ai/session/info`.
 */
object AcpExt {
    fun method(name: String): String {
        val n = name.trim().removePrefix("_")
        return "_$n"
    }
}

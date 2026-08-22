package dev.grokback.app.acp

import android.net.Uri
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class PairingQr(
    val hostName: String?,
    val wsUrl: String,
    val secret: String,
    val bridgeUrl: String?,
    val bridgeToken: String?,
)

object PairingQrParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): PairingQr? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("{")) return parseJson(t)
        if (t.startsWith("grokback:") || t.startsWith("scrollback:")) return parseUri(t)
        return parseJson(t)
    }

    private fun parseJson(t: String): PairingQr? {
        val obj = runCatching { json.parseToJsonElement(t) as? JsonObject }.getOrNull() ?: return null
        val ws = obj.str("ws") ?: obj.str("wsUrl") ?: obj.str("url") ?: return null
        val secret = obj.str("secret") ?: obj.str("sec") ?: return null
        return PairingQr(
            hostName = obj.str("name") ?: obj.str("hostName"),
            wsUrl = WsUrl.normalize(ws),
            secret = secret,
            bridgeUrl = obj.str("bridge") ?: obj.str("bridgeUrl"),
            bridgeToken = obj.str("bridgeToken") ?: obj.str("bt") ?: obj.str("token"),
        )
    }

    private fun parseUri(t: String): PairingQr? {
        val uri = runCatching { Uri.parse(t) }.getOrNull() ?: return null
        val ws = uri.getQueryParameter("ws") ?: uri.getQueryParameter("url") ?: return null
        val secret = uri.getQueryParameter("secret") ?: uri.getQueryParameter("sec") ?: return null
        return PairingQr(
            hostName = uri.getQueryParameter("name"),
            wsUrl = WsUrl.normalize(ws),
            secret = secret,
            bridgeUrl = uri.getQueryParameter("bridge"),
            bridgeToken = uri.getQueryParameter("bridgeToken")
                ?: uri.getQueryParameter("token"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

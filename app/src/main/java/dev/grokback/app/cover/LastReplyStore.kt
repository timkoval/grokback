package dev.grokback.app.cover

import android.content.Context

object LastReplyStore {
    private const val PREFS = "grokback_cover"
    private const val KEY_TEXT = "last_reply"
    private const val KEY_HOST = "host"
    private const val KEY_STATUS = "status"

    fun publish(ctx: Context, host: String, text: String, status: String = "idle") {
        val line = text.replace('\n', ' ').trim().take(280)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_HOST, host.ifBlank { "grokback" })
            .putString(KEY_TEXT, line.ifBlank { "—" })
            .putString(KEY_STATUS, status)
            .apply()
        LastReplyWidget.refreshAll(ctx)
    }

    fun host(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HOST, "grokback") ?: "grokback"

    fun text(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TEXT, "no reply yet") ?: "no reply yet"

    fun status(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STATUS, "idle") ?: "idle"
}

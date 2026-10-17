package dev.grokback.app.voice

import java.util.Locale

/** What on-device TTS should say. Auto-speak is a lead, never a dump. */
object SpeakLine {
    const val MAX = 280
    const val CHUNK = 3500
    private val HIDDEN_TAGS = listOf("system-reminder", "system_reminder", "grokback-knowledge")
    private val CYR = '\u0400'..'\u04FF'

    fun forTurn(assistant: String): String {
        val raw = assistant.trim()
        if (raw.isEmpty() || raw.startsWith("<")) return "done"
        val t = forReadAloud(assistant)
        if (t.isEmpty()) return "done"
        if (t.length <= MAX) return t
        return lead(t, MAX).ifBlank { "done" }
    }

    /**
     * On-demand read-aloud: spoken prose of a message, not "done".
     * Strips hidden tags, fenced code, and light markdown so TTS is listenable.
     */
    fun forReadAloud(source: String): String {
        var t = source
        for (tag in HIDDEN_TAGS) {
            t = t.replace(Regex("(?is)<$tag\\b[^>]*>[\\s\\S]*?</$tag>"), " ")
            t = t.replace(Regex("(?is)</?$tag\\b[^>]*>"), " ")
        }
        t = t.replace(Regex("(?is)<monitor-event\\b[^>]*>[\\s\\S]*?(/>|</monitor-event>)"), " ")
        t = t.replace(Regex("(?s)```[\\s\\S]*?```"), " code. ")
        t = t.replace(Regex("!\\[([^\\]]*)]\\([^)]+\\)"), "$1")
        t = t.replace(Regex("`([^`]+)`"), "$1")
        t = t.replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
        t = t.replace(Regex("https?://\\S+"), " link ")
        t = t.replace(Regex("(?m)^\\s*\\|.*\\|\\s*$"), " ")
        t = t.replace(Regex("^#{1,6}\\s+", RegexOption.MULTILINE), "")
        t = t.replace(Regex("[*_~]{1,3}"), "")
        t = t.replace('_', ' ')
        return t.replace(Regex("\\s+"), " ").trim()
    }

    fun lead(text: String, max: Int = MAX): String {
        val t = text.trim()
        if (t.length <= max) return t
        val window = t.take(max)
        val punct = listOf(". ", "! ", "? ", "… ")
            .map { window.lastIndexOf(it) }
            .filter { it >= 24 }
            .maxOrNull()
        if (punct != null) return window.take(punct + 1).trim()
        val sp = window.lastIndexOf(' ')
        if (sp >= 24) return window.take(sp).trim()
        return ""
    }

    fun chunks(text: String, max: Int = CHUNK): List<String> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        val cap = max.coerceAtLeast(32)
        if (t.length <= cap) return listOf(t)
        val out = mutableListOf<String>()
        var rest = t
        while (rest.length > cap) {
            val window = rest.take(cap)
            val punct = listOf(". ", "! ", "? ")
                .map { window.lastIndexOf(it) }
                .filter { it >= cap / 2 }
                .maxOrNull()
            val cut = when {
                punct != null -> punct + 1
                window.lastIndexOf('\n') >= cap / 2 -> window.lastIndexOf('\n') + 1
                window.lastIndexOf(' ') >= cap / 2 -> window.lastIndexOf(' ')
                else -> cap
            }
            val piece = window.take(cut).trim()
            if (piece.isNotEmpty()) out += piece
            rest = rest.drop(cut).trimStart()
        }
        if (rest.isNotBlank()) out += rest
        return out
    }

    fun localeTag(text: String): String {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return ""
        val cyr = letters.count { it in CYR }
        return if (cyr * 2 >= letters.length) "ru-RU" else "en-US"
    }

    fun localeOf(text: String): Locale = when (localeTag(text)) {
        "ru-RU" -> Locale("ru", "RU")
        "en-US" -> Locale.US
        else -> Locale.getDefault()
    }

    fun spokenName(tool: String): String =
        tool.trim().replace('_', ' ').replace('-', ' ').ifBlank { "a tool" }

    fun forPermission(tool: String): String = "needs approval. ${spokenName(tool)}"

    fun forRoutine(): String = "routine done"

    fun rateLabel(rate: Float): String = when {
        rate < 0.9f -> "slow"
        rate < 1.02f -> "normal"
        else -> "fast"
    }

    fun nextRate(rate: Float): Float = when {
        rate < 0.9f -> 0.95f
        rate < 1.02f -> 1.10f
        else -> 0.85f
    }

    /** Piper `--length-scale`: higher is slower. */
    fun lengthScale(rate: Float): Float = when {
        rate < 0.9f -> 1.2f
        rate < 1.02f -> 1.0f
        else -> 0.85f
    }
}

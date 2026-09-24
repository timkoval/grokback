package dev.grokback.app.voice

/** What on-device TTS should say. Never a dump of the transcript. */
object SpeakLine {
    const val MAX = 280

    fun forTurn(assistant: String): String {
        val t = assistant.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty() || t.startsWith("<")) return "done"
        if (t.length <= MAX) return t
        return "done"
    }

    fun forPermission(tool: String): String {
        val name = tool.trim().ifBlank { "a tool" }
        return "needs approval. $name"
    }

    fun forRoutine(): String = "routine done"
}

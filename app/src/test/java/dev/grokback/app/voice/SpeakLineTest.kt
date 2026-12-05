package dev.grokback.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakLineTest {
    @Test
    fun shortReplySpoken() {
        assertEquals("ok, next.", SpeakLine.forTurn("ok, next."))
    }

    @Test
    fun longReplyIsDone() {
        assertEquals("done", SpeakLine.forTurn("x".repeat(300)))
    }

    @Test
    fun hiddenBlockIsDone() {
        assertEquals("done", SpeakLine.forTurn("<system-reminder>nope"))
    }

    @Test
    fun permissionNamesTool() {
        assertEquals("needs approval. bash", SpeakLine.forPermission("bash"))
        assertEquals("needs approval. web search", SpeakLine.forPermission("web_search"))
    }

    @Test
    fun longReplySpeaksLead() {
        val body = "Host time is 14:02. " + "more words here. ".repeat(40)
        val spoken = SpeakLine.forTurn(body)
        assert(spoken.startsWith("Host time is 14:02."))
        assert(spoken.length <= SpeakLine.MAX)
        assert(spoken != "done")
    }

    @Test
    fun localeFromScript() {
        assertEquals("ru-RU", SpeakLine.localeTag("Привет, как дела"))
        assertEquals("en-US", SpeakLine.localeTag("hello there"))
        assertEquals("", SpeakLine.localeTag("123"))
    }

    @Test
    fun readAloudStripsUrl() {
        assertEquals("See link now.", SpeakLine.forReadAloud("See https://example.com/x now."))
    }

    @Test
    fun readAloudKeepsLongProse() {
        val body = "The host clock is 14:02. " + "next. ".repeat(80)
        val spoken = SpeakLine.forReadAloud(body)
        assert(spoken.startsWith("The host clock is 14:02."))
        assert(spoken.length > SpeakLine.MAX)
        assert(spoken != "done")
    }

    @Test
    fun readAloudStripsHiddenAndFence() {
        val src = """
            Hello **world**.
            <system-reminder>secret</system-reminder>
            ```kotlin
            fun x() = 1
            ```
            See [docs](https://example.com).
        """.trimIndent()
        val spoken = SpeakLine.forReadAloud(src)
        assertEquals("Hello world. code. See docs.", spoken)
    }

    @Test
    fun readAloudEmptyWhenBlank() {
        assertEquals("", SpeakLine.forReadAloud("   "))
        assertEquals("", SpeakLine.forReadAloud("<system-reminder>x</system-reminder>"))
    }

    @Test
    fun chunksSplitLongText() {
        val t = "word ".repeat(200).trim()
        val parts = SpeakLine.chunks(t, max = 80)
        assert(parts.size > 1)
        assertEquals(t.replace(Regex("\\s+"), " "), parts.joinToString(" ").replace(Regex("\\s+"), " "))
        assert(parts.all { it.length <= 80 })
    }
}

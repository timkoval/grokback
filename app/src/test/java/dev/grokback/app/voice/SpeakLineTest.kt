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
    }
}

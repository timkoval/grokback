package dev.grokback.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnChromeTest {
    @Test
    fun formatsCompactTokens() {
        assertEquals("12", formatTokens(12))
        assertEquals("1.2K", formatTokens(1200))
        assertEquals("12K", formatTokens(12_000))
        assertEquals("1.2M", formatTokens(1_200_000))
    }

    @Test
    fun formatsElapsedLikePager() {
        assertEquals("0.5s", formatElapsed(500))
        assertEquals("5.2s", formatElapsed(5200))
        assertEquals("10s", formatElapsed(10_000))
        assertEquals("32s", formatElapsed(32_000))
        assertEquals("1m0s", formatElapsed(60_000))
        assertEquals("1m20s", formatElapsed(80_000))
        assertEquals("1h2m3s", formatElapsed(3_723_000))
    }

    @Test
    fun turnTokenChipMatchesPagerGlyph() {
        assertEquals("", formatTurnTokens(0))
        assertEquals("", formatTurnTokens(-1))
        assertEquals("⇣12", formatTurnTokens(12))
        assertEquals("⇣12K", formatTurnTokens(12_000))
    }

    @Test
    fun retryLabelIncludesAttempt() {
        assertEquals(
            "Retrying (attempt 2/5)…",
            activityLabel(TurnActivity.Retrying, null, 2, 5),
        )
        assertEquals("Compacting…", activityLabel(TurnActivity.Compacting, null, null, null))
        assertEquals("Thinking…", activityLabel(TurnActivity.Thinking, null, null, null))
    }

    @Test
    fun contextWarnsNearFull() {
        assertEquals(Red, contextColor(96f))
        assertEquals(Amber, contextColor(80f))
        assertTrue(contextColor(10f) == Fg)
    }
}

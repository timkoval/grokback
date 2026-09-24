package dev.grokback.app.ui

import dev.grokback.app.data.SessionStatus
import dev.grokback.app.data.ToolStatus
import dev.grokback.app.data.TranscriptItem
import dev.grokback.app.data.TranscriptKind
import dev.grokback.app.data.TranscriptPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingTest {
    @Test
    fun idleDoesNotEchoAssistant() {
        val b = briefingOf(
            status = SessionStatus.Idle,
            activity = TurnActivity.Idle,
            activityTool = null,
            pendingTool = null,
            pendingSummary = null,
            items = listOf(
                item(TranscriptKind.User, "hello"),
                item(TranscriptKind.Assistant, "ready when you are"),
            ),
            compactHint = false,
            nextRoutineHint = null,
            topic = "life",
        )
        assertEquals("idle", b.verb)
        assertTrue(b.lines.none { it.contains("ready when you are") })
        assertTrue(b.lines.any { it.startsWith("topic") })
        assertEquals(false, b.accentAmber)
    }

    @Test
    fun permissionLeadsAndAmbers() {
        val b = briefingOf(
            status = SessionStatus.AwaitingPermission,
            activity = TurnActivity.WaitingPermission,
            activityTool = "bash",
            pendingTool = "bash",
            pendingSummary = "git push",
            items = emptyList(),
            compactHint = false,
            nextRoutineHint = null,
            topic = null,
        )
        assertEquals("auth", b.verb)
        assertTrue(b.accentAmber)
        assertTrue(b.lines.first().contains("git push"))
    }

    @Test
    fun toolVerbFromTitle() {
        val b = briefingOf(
            status = SessionStatus.Running,
            activity = TurnActivity.Tool,
            activityTool = "grep pattern",
            pendingTool = null,
            pendingSummary = null,
            items = listOf(
                TranscriptItem(
                    id = "t1",
                    sessionId = "s",
                    kind = TranscriptKind.Tool,
                    createdAt = 1,
                    payload = TranscriptPayload.Tool(
                        toolCallId = "1",
                        title = "grep",
                        status = ToolStatus.Running,
                        rawInputSummary = "pattern",
                        output = "",
                    ),
                ),
            ),
            compactHint = true,
            nextRoutineHint = "every 1d",
            topic = null,
        )
        assertEquals("searching", b.verb)
        assertTrue(b.lines.any { it.contains("grep") })
        assertTrue(b.lines.any { it.contains("ctx tight") })
        assertTrue(b.lines.any { it.contains("every 1d") })
    }

    private fun item(kind: TranscriptKind, text: String) = TranscriptItem(
        id = text,
        sessionId = "s",
        kind = kind,
        createdAt = 0,
        payload = TranscriptPayload.Text(text),
    )
}

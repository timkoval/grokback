package dev.grokback.app.ui

import dev.grokback.app.data.SessionStatus
import dev.grokback.app.data.WorkstreamKind
import dev.grokback.app.data.WorkstreamRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkstreamBindTest {
    @Test
    fun catalogWinsOverMemory() {
        val listed = listOf(ws("home", "acp-home"), ws("w_p2", "acp-p2"))
        val mem = mapOf("home" to "stale")
        assertEquals(
            "acp-home",
            WorkstreamBind.acpForFocus("home", listed, mem, lastSessionId = "other"),
        )
        assertEquals(
            "acp-p2",
            WorkstreamBind.acpForFocus("w_p2", listed, mem, lastSessionId = "acp-home"),
        )
    }

    @Test
    fun memoryFillsUnboundHome() {
        val listed = listOf(ws("home", null), ws("w_p2", "acp-p2"))
        val mem = mapOf("home" to "acp-home")
        assertEquals(
            "acp-home",
            WorkstreamBind.acpForFocus("home", listed, mem, lastSessionId = "acp-p2"),
        )
    }

    @Test
    fun lastSessionRebindsHomeUnlessOwnedByParallel() {
        val listed = listOf(ws("home", null), ws("w_p2", "acp-p2"))
        assertEquals(
            "acp-home",
            WorkstreamBind.acpForFocus(
                "home",
                listed,
                emptyMap(),
                lastSessionId = "acp-home",
            ),
        )
        assertNull(
            WorkstreamBind.acpForFocus(
                "home",
                listed,
                emptyMap(),
                lastSessionId = "acp-p2",
            ),
        )
    }

    @Test
    fun parallelDoesNotClobberLastSession() {
        assertEquals(
            "acp-home",
            WorkstreamBind.lastSessionAfterEnter("w_p2", "acp-p2", "acp-home"),
        )
        assertEquals(
            "acp-home",
            WorkstreamBind.lastSessionAfterEnter("home", "acp-home", "old"),
        )
    }

    private fun ws(id: String, acp: String?) = WorkstreamRef(
        id = id,
        name = id,
        kind = if (id == "home") WorkstreamKind.Home else WorkstreamKind.Parallel,
        cwd = "/tmp",
        acpSessionId = acp,
        status = SessionStatus.Idle,
        topicLabel = null,
        pendingPerm = false,
        pendingSummary = null,
        model = null,
        parentId = if (id == "home") null else "home",
    )
}

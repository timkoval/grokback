package dev.grokback.app.acp

import org.junit.Assert.assertEquals
import org.junit.Test

class AcpExtTest {
    @Test
    fun prefixesUnderscoreOnce() {
        assertEquals("_x.ai/session/info", AcpExt.method("x.ai/session/info"))
        assertEquals("_x.ai/session/info", AcpExt.method("_x.ai/session/info"))
    }
}

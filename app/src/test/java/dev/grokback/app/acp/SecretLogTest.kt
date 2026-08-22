package dev.grokback.app.acp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretLogTest {
    @Test
    fun redactsBearerAndSecret() {
        val raw = "Authorization: Bearer super-secret-token"
        val out = SecretLog.redact(raw)
        assertFalse(out.contains("super-secret-token"))
        assertTrue(out.contains("<redacted>"))
    }
}

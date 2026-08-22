package dev.grokback.app.acp

import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeClientTest {
    @Test
    fun joinStripsTrailingSlash() {
        assertEquals(
            "http://10.0.0.1:7429/v1/sessions",
            BridgeClient.join("http://10.0.0.1:7429/", "/v1/sessions"),
        )
    }
}

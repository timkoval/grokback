package dev.grokback.app.acp

import org.junit.Assert.assertEquals
import org.junit.Test

class WsUrlTest {
    @Test
    fun appendsWsPath() {
        assertEquals("ws://10.0.0.5:2419/ws", WsUrl.normalize("10.0.0.5:2419"))
        assertEquals("ws://10.0.0.5:2419/ws", WsUrl.normalize("ws://10.0.0.5:2419"))
        assertEquals("ws://10.0.0.5:2419/ws", WsUrl.normalize("ws://10.0.0.5:2419/"))
        assertEquals("ws://10.0.0.5:2419/ws", WsUrl.normalize("ws://10.0.0.5:2419/ws"))
        assertEquals("wss://box:2419/ws", WsUrl.normalize("wss://box:2419"))
        assertEquals(
            "wss://ai.tail6629e.ts.net:8443/ws",
            WsUrl.normalize("ai.tail6629e.ts.net:8443"),
        )
        assertEquals(
            "wss://ai.tail6629e.ts.net:8443/ws",
            WsUrl.normalize("https://ai.tail6629e.ts.net:8443"),
        )
        assertEquals("ws://10.0.0.5:2419/ws", WsUrl.normalize("http://10.0.0.5:2419"))
    }
}

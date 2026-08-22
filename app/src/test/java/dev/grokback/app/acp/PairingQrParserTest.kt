package dev.grokback.app.acp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PairingQrParserTest {
    @Test
    fun parsesBothEndpoints() {
        val raw = """
            {"grokback":1,"name":"ai","ws":"ai.tail6629e.ts.net:8443",
             "secret":"s1","bridge":"https://ai.tail6629e.ts.net:8444","bridgeToken":"t1"}
        """.trimIndent()
        val p = PairingQrParser.parse(raw)
        assertNotNull(p)
        assertEquals("ai", p!!.hostName)
        assertEquals("wss://ai.tail6629e.ts.net:8443/ws", p.wsUrl)
        assertEquals("s1", p.secret)
        assertEquals("https://ai.tail6629e.ts.net:8444", p.bridgeUrl)
        assertEquals("t1", p.bridgeToken)
    }

    @Test
    fun stillParsesLegacyScrollbackKey() {
        val p = PairingQrParser.parse(
            """{"scrollback":1,"ws":"10.0.0.5:2419","secret":"s"}""",
        )
        assertNotNull(p)
        assertEquals("ws://10.0.0.5:2419/ws", p!!.wsUrl)
    }

    @Test
    fun rejectsEmpty() {
        assertNull(PairingQrParser.parse(""))
        assertNull(PairingQrParser.parse("not-json"))
    }
}

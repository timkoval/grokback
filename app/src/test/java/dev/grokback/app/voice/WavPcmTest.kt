package dev.grokback.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class WavPcmTest {
    @Test
    fun wavHeaderIs44PlusPcm() {
        val pcm = ByteArray(3200)
        val wav = pcm16leWav(pcm, 16000)
        assertEquals(44 + 3200, wav.size)
        assertEquals("RIFF", wav.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", wav.copyOfRange(8, 12).decodeToString())
        assertEquals("data", wav.copyOfRange(36, 40).decodeToString())
        assert(!wavTooQuiet(wav))
        assert(wavTooQuiet(pcm16leWav(ByteArray(0), 16000)))
    }

    @Test
    fun resample48kTo16k() {
        val pcm = ByteArray(48000 * 2)
        val out = resampleTo16k(pcm, 48_000)
        assertEquals(16_000 * 2, out.size)
    }
}

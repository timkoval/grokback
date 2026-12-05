package dev.grokback.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** 16 kHz mono PCM16 WAV for host Whisper. */
class WavRecorder {
    @Volatile private var rec: AudioRecord? = null
    @Volatile private var running = false
    private val pcm = ByteArrayOutputStream()
    private var worker: Thread? = null
    private var captureRate = SAMPLE_RATE

    val isRunning: Boolean get() = running

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val opened = openRecord() ?: return false
        synchronized(pcm) { pcm.reset() }
        rec = opened.first
        captureRate = opened.second
        val ar = opened.first
        val bufSize = opened.third
        running = true
        ar.startRecording()
        worker = thread(name = "gb-wav") {
            val buf = ByteArray(bufSize.coerceAtLeast(4096))
            while (running) {
                val n = ar.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (n > 0) synchronized(pcm) { pcm.write(buf, 0, n) }
            }
        }
        return true
    }

    fun stop(): ByteArray {
        running = false
        val ar = rec
        try {
            ar?.stop()
        } catch (_: Exception) {
        }
        worker?.join(1_500)
        worker = null
        try {
            ar?.release()
        } catch (_: Exception) {
        }
        rec = null
        val data = synchronized(pcm) { pcm.toByteArray() }
        synchronized(pcm) { pcm.reset() }
        val pcm16 = resampleTo16k(data, captureRate)
        captureRate = SAMPLE_RATE
        return pcm16leWav(pcm16, SAMPLE_RATE)
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(): Triple<AudioRecord, Int, Int>? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.DEFAULT,
        )
        val rates = intArrayOf(SAMPLE_RATE, 44_100, 48_000)
        for (source in sources) {
            for (sr in rates) {
                val min = AudioRecord.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                if (min <= 0) continue
                val buf = (min * 2).coerceAtLeast(sr / 5)
                val ar = runCatching {
                    AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sr)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build(),
                        )
                        .setBufferSizeInBytes(buf)
                        .build()
                }.getOrNull()
                if (ar != null && ar.state == AudioRecord.STATE_INITIALIZED) {
                    return Triple(ar, sr, buf)
                }
                ar?.release()
            }
        }
        return null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val MAX_MS = 30_000L
        const val LISTEN_MS = 10_000L
    }
}

/** Only header-only captures — never drop quiet speech. */
fun wavTooQuiet(wav: ByteArray): Boolean = wav.size <= 44

fun resampleTo16k(pcm: ByteArray, fromRate: Int): ByteArray {
    if (fromRate == WavRecorder.SAMPLE_RATE || pcm.size < 4) return pcm
    val samples = pcm.size / 2
    val outSamples = (samples.toLong() * WavRecorder.SAMPLE_RATE / fromRate).toInt().coerceAtLeast(1)
    val out = ByteArray(outSamples * 2)
    var i = 0
    while (i < outSamples) {
        val src = (i.toLong() * fromRate / WavRecorder.SAMPLE_RATE).toInt().coerceIn(0, samples - 1)
        out[i * 2] = pcm[src * 2]
        out[i * 2 + 1] = pcm[src * 2 + 1]
        i++
    }
    return out
}

fun pcm16leWav(pcm: ByteArray, sampleRate: Int): ByteArray {
    val out = ByteArray(44 + pcm.size)
    val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray())
    bb.putInt(36 + pcm.size)
    bb.put("WAVE".toByteArray())
    bb.put("fmt ".toByteArray())
    bb.putInt(16)
    bb.putShort(1)
    bb.putShort(1)
    bb.putInt(sampleRate)
    bb.putInt(sampleRate * 2)
    bb.putShort(2)
    bb.putShort(16)
    bb.put("data".toByteArray())
    bb.putInt(pcm.size)
    bb.put(pcm)
    return out
}

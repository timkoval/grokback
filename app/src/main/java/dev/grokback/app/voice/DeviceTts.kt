package dev.grokback.app.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

class DeviceTts(context: Context) {
    private val app = context.applicationContext
    private var engine: TextToSpeech? = null
    private var ready = false
    private val onDone = AtomicReference<(() -> Unit)?>(null)

    fun ensure() {
        if (engine != null) return
        engine = TextToSpeech(app) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                engine?.language = Locale.getDefault()
            }
        }.also { tts ->
            tts.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        onDone.getAndSet(null)?.invoke()
                    }
                    @Deprecated("deprecated")
                    override fun onError(utteranceId: String?) {
                        onDone.getAndSet(null)?.invoke()
                    }
                },
            )
        }
    }

    fun speak(text: String, then: (() -> Unit)? = null) {
        ensure()
        val tts = engine
        if (!ready || tts == null) {
            then?.invoke()
            return
        }
        onDone.set(then)
        val clipped = text.take(400)
        val params = Bundle()
        tts.speak(clipped, TextToSpeech.QUEUE_FLUSH, params, "grokback")
    }

    fun stop() {
        onDone.set(null)
        engine?.stop()
    }

    fun shutdown() {
        stop()
        engine?.shutdown()
        engine = null
        ready = false
    }
}

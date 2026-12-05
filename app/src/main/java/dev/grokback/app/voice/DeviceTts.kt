package dev.grokback.app.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class TtsVoiceOpt(
    val name: String,
    val label: String,
    val language: String,
    val local: Boolean,
)

class DeviceTts(context: Context) {
    private val app = context.applicationContext
    private var engine: TextToSpeech? = null
    private var ready = false
    private val onDone = AtomicReference<(() -> Unit)?>(null)
    private val remaining = ConcurrentHashMap.newKeySet<String>()
    private val seq = AtomicInteger(0)
    private var pending: Pair<String, (() -> Unit)?>? = null
    var onReady: (() -> Unit)? = null
    var rate: Float = 0.95f
    var preferredVoice: String = ""

    fun ensure() {
        if (engine != null) return
        engine = TextToSpeech(app) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                engine?.language = Locale.getDefault()
                applyVoice(engine, "")
                val queued = pending
                pending = null
                if (queued != null) speak(queued.first, queued.second)
                onReady?.invoke()
            } else {
                pending?.second?.invoke()
                pending = null
            }
        }.also { tts ->
            tts.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        finish(utteranceId)
                    }
                    @Deprecated("deprecated")
                    override fun onError(utteranceId: String?) {
                        finish(utteranceId)
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        finish(utteranceId)
                    }
                },
            )
        }
    }

    fun listVoices(): List<TtsVoiceOpt> {
        val raw = engine?.voices ?: return emptyList()
        return raw
            .filter { v ->
                val lang = v.locale.language
                lang.equals("en", true) || lang.equals("ru", true)
            }
            .sortedWith(
                compareBy<Voice> { it.isNetworkConnectionRequired }
                    .thenBy { it.locale.toLanguageTag() }
                    .thenBy { it.name },
            )
            .map { v ->
                val kind = if (v.isNetworkConnectionRequired) "net" else "on-device"
                TtsVoiceOpt(
                    name = v.name,
                    label = "${v.locale.toLanguageTag()} $kind",
                    language = v.locale.language,
                    local = !v.isNetworkConnectionRequired,
                )
            }
            .distinctBy { it.name }
    }

    fun speak(text: String, then: (() -> Unit)? = null) {
        ensure()
        val tts = engine
        if (!ready || tts == null) {
            pending = text to then
            return
        }
        pending = null
        remaining.clear()
        onDone.set(then)
        applyVoice(tts, text)
        val max = runCatching { TextToSpeech.getMaxSpeechInputLength() }
            .getOrDefault(4000)
            .coerceAtMost(4000)
            .minus(64)
            .coerceAtLeast(200)
        val parts = SpeakLine.chunks(text, max)
        if (parts.isEmpty()) {
            onDone.getAndSet(null)?.invoke()
            return
        }
        val params = Bundle()
        parts.forEachIndexed { i, chunk ->
            if (i > 0) {
                val sid = "gb-${seq.incrementAndGet()}"
                remaining.add(sid)
                tts.playSilentUtterance(180, TextToSpeech.QUEUE_ADD, sid)
            }
            val id = "gb-${seq.incrementAndGet()}"
            remaining.add(id)
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(chunk, mode, params, id)
        }
    }

    fun stop() {
        pending = null
        remaining.clear()
        onDone.set(null)
        engine?.stop()
    }

    fun shutdown() {
        stop()
        engine?.shutdown()
        engine = null
        ready = false
    }

    private fun applyVoice(tts: TextToSpeech?, text: String) {
        val engine = tts ?: return
        engine.setSpeechRate(rate.coerceIn(0.7f, 1.3f))
        engine.setPitch(1.0f)
        val loc = SpeakLine.localeOf(text)
        val tag = SpeakLine.localeTag(text)
        val voices = engine.voices
        val pref = preferredVoice
        val matchLang: (Voice) -> Boolean = { v ->
            tag.isEmpty() || v.locale.language.equals(loc.language, true)
        }
        val chosen = when {
            pref.isNotBlank() -> {
                val named = voices?.find { it.name == pref }
                if (named != null && matchLang(named)) named
                else voices?.find { matchLang(it) && !it.isNetworkConnectionRequired }
                    ?: voices?.find { matchLang(it) }
            }
            else -> voices?.find { matchLang(it) && !it.isNetworkConnectionRequired }
                ?: voices?.find { matchLang(it) }
        }
        if (chosen != null) engine.voice = chosen
        else engine.language = loc
    }

    private fun finish(utteranceId: String?) {
        if (utteranceId == null || !remaining.remove(utteranceId)) return
        if (remaining.isEmpty()) onDone.getAndSet(null)?.invoke()
    }
}

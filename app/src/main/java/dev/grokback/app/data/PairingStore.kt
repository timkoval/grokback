package dev.grokback.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Stores host pairing. The secret is written only here — never logged.
 */
class PairingStore(context: Context) {
    private val prefs: SharedPreferences
    private val json = Json { ignoreUnknownKeys = true }

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            context,
            "grokback_pairing",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var hostName: String
        get() = prefs.getString(KEY_NAME, "") ?: ""
        set(value) { prefs.edit().putString(KEY_NAME, value).apply() }

    var wsUrl: String
        get() = prefs.getString(KEY_URL, "") ?: ""
        set(value) { prefs.edit().putString(KEY_URL, value).apply() }

    var secret: String
        get() = prefs.getString(KEY_SECRET, "") ?: ""
        set(value) { prefs.edit().putString(KEY_SECRET, value).apply() }

    var cwd: String
        get() = prefs.getString(KEY_CWD, "") ?: ""
        set(value) { prefs.edit().putString(KEY_CWD, value).apply() }

    var lastSessionId: String
        get() = prefs.getString(KEY_SESSION, "") ?: ""
        set(value) { prefs.edit().putString(KEY_SESSION, value).apply() }

    var alwaysApprove: Boolean
        get() = prefs.getBoolean(KEY_YOLO, false)
        set(value) { prefs.edit().putBoolean(KEY_YOLO, value).apply() }

    var bridgeUrl: String
        get() = prefs.getString(KEY_BRIDGE, "") ?: ""
        set(value) { prefs.edit().putString(KEY_BRIDGE, value).apply() }

    var bridgeToken: String
        get() = prefs.getString(KEY_BRIDGE_TOKEN, "") ?: ""
        set(value) { prefs.edit().putString(KEY_BRIDGE_TOKEN, value).apply() }

    var biometric: Boolean
        get() = prefs.getBoolean(KEY_BIO, false)
        set(value) { prefs.edit().putBoolean(KEY_BIO, value).apply() }

    var queuedPrompt: String
        get() = prefs.getString(KEY_QUEUE, "") ?: ""
        set(value) { prefs.edit().putString(KEY_QUEUE, value).apply() }

    fun hasHost(): Boolean =
        secret.isNotBlank() && wsUrl.isNotBlank()

    var autoScroll: Boolean
        get() = prefs.getBoolean(KEY_AUTOSCROLL, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTOSCROLL, value).apply() }

    var ttsEnabled: Boolean
        get() = prefs.getBoolean(KEY_TTS, true)
        set(value) { prefs.edit().putBoolean(KEY_TTS, value).apply() }

    var ttsRate: Float
        get() = prefs.getFloat(KEY_TTS_RATE, 0.95f)
        set(value) { prefs.edit().putFloat(KEY_TTS_RATE, value).apply() }

    var ttsVoice: String
        get() = prefs.getString(KEY_TTS_VOICE, "") ?: ""
        set(value) { prefs.edit().putString(KEY_TTS_VOICE, value).apply() }

    /** Host Whisper when the bridge has a model; otherwise Android SpeechRecognizer. */
    var hostStt: Boolean
        get() = prefs.getBoolean(KEY_HOST_STT, true)
        set(value) { prefs.edit().putBoolean(KEY_HOST_STT, value).apply() }

    var hostPiper: Boolean
        get() = prefs.getBoolean(KEY_HOST_PIPER, true)
        set(value) { prefs.edit().putBoolean(KEY_HOST_PIPER, value).apply() }

    /** After TTS finishes a reply (or a permission prompt), arm the mic. Off = tap mic. */
    var listenAfterSpeak: Boolean
        get() = prefs.getBoolean(KEY_LISTEN_AFTER, false)
        set(value) { prefs.edit().putBoolean(KEY_LISTEN_AFTER, value).apply() }

    /** `workstreams` (home chip) is default; `sessions` is the old list. */
    var homeMode: String
        get() = prefs.getString(KEY_HOME_MODE, "workstreams") ?: "workstreams"
        set(value) { prefs.edit().putString(KEY_HOME_MODE, value).apply() }

    var homeWorkstreamId: String
        get() = prefs.getString(KEY_HOME_WS, "") ?: ""
        set(value) { prefs.edit().putString(KEY_HOME_WS, value).apply() }

    val workstreamsHome: Boolean get() = homeMode == "workstreams"

    fun loadCache(): List<CachedSession> {
        val raw = prefs.getString(KEY_CACHE, "[]") ?: "[]"
        return runCatching { json.decodeFromString<List<CachedSession>>(raw) }.getOrDefault(emptyList())
    }

    fun saveCache(items: List<CachedSession>) {
        prefs.edit().putString(KEY_CACHE, json.encodeToString(items.take(40))).apply()
    }

    fun upsertCache(item: CachedSession) {
        val next = (listOf(item) + loadCache().filter { it.id != item.id }).take(40)
        saveCache(next)
    }

    fun forget() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_NAME = "host_name"
        private const val KEY_URL = "ws_url"
        private const val KEY_SECRET = "secret"
        private const val KEY_CWD = "cwd"
        private const val KEY_SESSION = "last_session"
        private const val KEY_YOLO = "always_approve"
        private const val KEY_BRIDGE = "bridge_url"
        private const val KEY_BRIDGE_TOKEN = "bridge_token"
        private const val KEY_BIO = "biometric"
        private const val KEY_QUEUE = "queued_prompt"
        private const val KEY_AUTOSCROLL = "auto_scroll"
        private const val KEY_CACHE = "session_cache"
        private const val KEY_HOME_MODE = "home_mode"
        private const val KEY_HOME_WS = "home_workstream_id"
        private const val KEY_TTS = "tts_enabled"
        private const val KEY_TTS_RATE = "tts_rate"
        private const val KEY_TTS_VOICE = "tts_voice"
        private const val KEY_HOST_STT = "host_stt"
        private const val KEY_HOST_PIPER = "host_piper"
        private const val KEY_LISTEN_AFTER = "listen_after_speak"
    }
}

@Serializable
data class CachedSession(
    val id: String,
    val title: String,
    val cwd: String,
    val updatedAt: Long,
    val model: String? = null,
)

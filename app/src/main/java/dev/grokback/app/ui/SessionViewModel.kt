package dev.grokback.app.ui

import android.app.Application
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.grokback.app.GrokbackApp
import dev.grokback.app.acp.AcpClient
import dev.grokback.app.acp.AcpEvent
import dev.grokback.app.acp.AcpException
import dev.grokback.app.acp.BridgeClient
import dev.grokback.app.acp.PairingQrParser
import dev.grokback.app.acp.WsUrl
import android.net.Uri
import android.provider.OpenableColumns
import dev.grokback.app.data.ArchiveHit
import dev.grokback.app.data.KnowledgeHit
import dev.grokback.app.data.Artifact
import dev.grokback.app.data.ArtifactIndex
import dev.grokback.app.data.ArtifactSave
import dev.grokback.app.data.CachedSession
import dev.grokback.app.data.Filter
import dev.grokback.app.data.McpRef
import dev.grokback.app.data.PendingPermission
import dev.grokback.app.data.PendingPlanApproval
import dev.grokback.app.data.PendingUserQuestion
import dev.grokback.app.acp.ExtMethodParse
import dev.grokback.app.data.PromptAttachment
import dev.grokback.app.data.PermissionChoice
import dev.grokback.app.data.SessionRef
import dev.grokback.app.data.SessionStatus
import dev.grokback.app.data.WorkstreamRef
import dev.grokback.app.data.PlanParse
import dev.grokback.app.data.PlanSnapshot
import dev.grokback.app.data.PlanTodo
import dev.grokback.app.data.SessionTab
import dev.grokback.app.data.SlashCommand
import dev.grokback.app.data.TranscriptItem
import dev.grokback.app.data.TranscriptKind
import dev.grokback.app.data.TranscriptPayload
import dev.grokback.app.data.hiddenUserEcho
import dev.grokback.app.service.KeepAliveService
import dev.grokback.app.update.AppUpdate
import dev.grokback.app.update.HostAppRelease
import android.content.Context
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class UiState(
    val screen: Screen = Screen.Pairing,
    val hostName: String = "desk",
    val wsUrl: String = "ws://127.0.0.1:2419/ws",
    val secret: String = "",
    val cwd: String = "",
    val loadSessionId: String = "",
    val alwaysApprove: Boolean = false,
    val bridgeUrl: String = "",
    val bridgeToken: String = "",
    val bridgeOk: Boolean = false,
    val biometric: Boolean = false,
    val unlocked: Boolean = true,
    val autoScroll: Boolean = true,
    val connecting: Boolean = false,
    val reconnecting: Boolean = false,
    val error: String? = null,
    val sessionId: String? = null,
    val model: String? = null,
    val status: SessionStatus = SessionStatus.Unknown,
    val items: List<TranscriptItem> = emptyList(),
    val pending: PendingPermission? = null,
    val pendingPlan: PendingPlanApproval? = null,
    val pendingQuestion: PendingUserQuestion? = null,
    val composer: String = "",
    val fontSp: Int = 16,
    val sessions: List<SessionRef> = emptyList(),
    val sessionQuery: String = "",
    val filter: Filter = Filter.All,
    val creating: Boolean = false,
    val tab: SessionTab = SessionTab.Transcript,
    val artifacts: List<Artifact> = emptyList(),
    val preview: Artifact? = null,
    val artifactBusyPath: String? = null,
    val artifactSaveNotice: String? = null,
    val artifactSaveUri: String? = null,
    val artifactSaveMime: String? = null,
    val planTodos: List<PlanTodo> = emptyList(),
    val planMd: String = "",
    val planMode: String = "",
    val commands: List<SlashCommand> = emptyList(),
    val paletteOpen: Boolean = false,
    val replaying: Boolean = false,
    val hasOlder: Boolean = false,
    val loadingOlder: Boolean = false,
    val historyStart: Long = 0,
    val scrollAnchorId: String? = null,
    val tokensUsed: Long? = null,
    val tokensTotal: Long? = null,
    val compactThreshold: Int = 85,
    val activity: TurnActivity = TurnActivity.Idle,
    val activityTool: String? = null,
    val activityStartedAt: Long? = null,
    val activityPhaseAt: Long? = null,
    val activityRetryAttempt: Int? = null,
    val activityRetryMax: Int? = null,
    val tokensAtTurnStart: Long? = null,
    val turnTokens: Long? = null,
    val contextSheetOpen: Boolean = false,
    val contextBreakdown: ContextBreakdown = ContextBreakdown(),
    val installedVersionCode: Long = 0,
    val installedVersionName: String = "",
    val hostApp: HostAppRelease? = null,
    val updateBusy: Boolean = false,
    val updateError: String? = null,
    val updateBytes: Long = 0,
    val updateTotal: Long = 0,
    val homeMode: String = "workstreams",
    val workstreams: List<WorkstreamRef> = emptyList(),
    val focusedWorkstreamId: String? = null,
    val archives: List<ArchiveHit> = emptyList(),
    val archiveQuery: String = "",
    val attachments: List<PromptAttachment> = emptyList(),
    val bots: List<WorkstreamRef> = emptyList(),
    val mcpServers: List<McpRef> = emptyList(),
    val pinnedMcp: List<String> = emptyList(),
    val mcpPaletteOpen: Boolean = false,
    val knowledgeQuery: String = "",
    val knowledgeHits: List<KnowledgeHit> = emptyList(),
    val nextRoutineHint: String? = null,
    val ttsEnabled: Boolean = true,
    val ttsRate: Float = 0.95f,
    val ttsVoice: String = "",
    val ttsVoices: List<dev.grokback.app.voice.TtsVoiceOpt> = emptyList(),
    val hostStt: Boolean = true,
    val hostPiper: Boolean = true,
    val listenAfterSpeak: Boolean = false,
    val whisperAvailable: Boolean = false,
    val whisperModel: String = "",
    val piperAvailable: Boolean = false,
    val piperVoice: String = "",
    val transcribing: Boolean = false,
    val speechLocale: String = "",
    val listenArmed: Boolean = false,
    val speakingItemId: String? = null,
) {
    val updateReady: Boolean
        get() {
            val h = hostApp ?: return false
            return h.available && h.versionCode > installedVersionCode
        }
    val contextPct: Float?
        get() {
            val u = tokensUsed ?: return null
            val t = tokensTotal ?: return null
            if (t <= 0) return null
            return (u.toDouble() / t.toDouble() * 100.0).toFloat()
        }
    val compactHint: Boolean
        get() = (contextPct ?: 0f) >= compactThreshold
    val topicLine: String?
        get() {
            val w = workstreams.find { it.id == focusedWorkstreamId } ?: return null
            return w.topicLabel?.ifBlank { null } ?: w.topicId?.ifBlank { null }
        }
    val filteredSessions: List<SessionRef>
        get() {
            val q = sessionQuery.trim().lowercase()
            return sessions.filter { s ->
                val matchesQ = q.isEmpty() ||
                    s.title.lowercase().contains(q) ||
                    s.cwd.lowercase().contains(q) ||
                    s.id.lowercase().contains(q)
                val matchesF = when (filter) {
                    Filter.All -> true
                    Filter.Active -> s.status == SessionStatus.Running || s.status == SessionStatus.Idle
                    Filter.Recent -> true
                }
                matchesQ && matchesF
            }
        }
}

enum class Screen { Pairing, Scan, Home, Settings, Session, Archives, Bots, Knowledge }

class SessionViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as GrokbackApp).pairingStore
    private val client = AcpClient()
    private val bridge = BridgeClient()
    private val appCtx = application
    private val tts = dev.grokback.app.voice.DeviceTts(application)
    private val piper = dev.grokback.app.voice.HostPiper(application)
    private var voiceTouched = false
    private var listenAfterTurn = false

    private val _state = MutableStateFlow(
        UiState(
            screen = if (store.hasHost()) Screen.Home else Screen.Pairing,
            hostName = store.hostName.ifBlank { "desk" },
            wsUrl = store.wsUrl.ifBlank { "ws://127.0.0.1:2419/ws" },
            secret = store.secret,
            cwd = store.cwd,
            loadSessionId = store.lastSessionId,
            alwaysApprove = store.alwaysApprove,
            bridgeUrl = store.bridgeUrl,
            bridgeToken = store.bridgeToken,
            biometric = store.biometric,
            unlocked = !store.biometric,
            autoScroll = store.autoScroll,
            ttsEnabled = store.ttsEnabled,
            ttsRate = store.ttsRate,
            ttsVoice = store.ttsVoice,
            hostStt = store.hostStt,
            hostPiper = store.hostPiper,
            listenAfterSpeak = store.listenAfterSpeak,
            homeMode = store.homeMode,
            installedVersionCode = AppUpdate.installedCode(application),
            installedVersionName = AppUpdate.installedName(application),
            sessions = store.loadCache().map { it.toRef() },
            commands = listOf(
                SlashCommand("cancel", "client", "session/cancel"),
                SlashCommand(
                    "new",
                    "client",
                    if (store.workstreamsHome) "switch project (new home cwd)" else "back to list · session/new",
                ),
                SlashCommand("sessions", "client", "session list"),
                SlashCommand("archives", "client", "search past conversations"),
                SlashCommand("knowledge", "client", "browse host knowledge"),
                SlashCommand("topic", "client", "/topic slug  pin retrieval topic"),
                SlashCommand("life", "client", "switch home to ~/life"),
                SlashCommand("bot", "client", "create named bot: /bot Name | job"),
                SlashCommand("bots", "client", "bot roster"),
                SlashCommand("mcp", "client", "pin host MCP @connector"),
                SlashCommand("loop", "client", "durable routine: /loop 1d prompt"),
                SlashCommand("parallel", "client", "work on this in parallel"),
                SlashCommand("compact", "client", "send /compact to agent"),
            ),
        ),
    )
    val state: StateFlow<UiState> = _state

    private var eventsJob: Job? = null
    private var promptJob: Job? = null
    private var reconnectJob: Job? = null
    private var followJob: Job? = null
    private val seenEventIds = LinkedHashSet<String>()
    private var assistantId: String? = null
    private var thoughtId: String? = null
    private var lastFlush = 0L
    private val pendingText = StringBuilder()
    private val pendingThought = StringBuilder()
    private var userDisconnect = false
    private val replayGate = Any()
    private val replayItems = mutableListOf<TranscriptItem>()
    @Volatile private var replaying = false
    private var itemSink: MutableList<TranscriptItem>? = null
    private val acpByStream = mutableMapOf<String, String>()
    private val cwdByStream = mutableMapOf<String, String>()
    private val cursorByAcp = mutableMapOf<String, JsonlCursor>()
    private val turnByAcp = mutableMapOf<String, TurnActivity>()
    private val pendingByAcp = mutableMapOf<String, PendingPermission?>()
    private var heartbeatJob: Job? = null
    private var pendingRoutineId: String? = null
    private val injectedTopicByStream = mutableMapOf<String, String>() // /topic reset only

    init {
        tts.rate = store.ttsRate
        tts.preferredVoice = store.ttsVoice
        tts.onReady = {
            viewModelScope.launch(Dispatchers.Default) {
                val voices = tts.listVoices()
                _state.update { it.copy(ttsVoices = voices) }
            }
        }
        if (store.workstreamsHome && store.cwd.isBlank()) {
            store.cwd = lifeCwd()
        }
        eventsJob = viewModelScope.launch {
            client.events.collect { ev -> handleEvent(ev) }
        }
        if (store.hasHost()) {
            viewModelScope.launch {
                yield()
                if (store.workstreamsHome) bootstrapHomeWorkstream()
                else refreshSessions()
            }
        }
    }

    private fun lifeCwd(): String {
        val home = System.getProperty("user.home") ?: "/home/tkoval"
        return "$home/life"
    }

    private fun isLifeCwd(cwd: String): Boolean =
        cwd.trimEnd('/').endsWith("/life")

    fun unlock() = _state.update { it.copy(unlocked = true) }

    fun onHostName(v: String) = _state.update { it.copy(hostName = v) }
    fun onWsUrl(v: String) = _state.update { it.copy(wsUrl = v) }
    fun onSecret(v: String) = _state.update { it.copy(secret = v) }
    fun onCwd(v: String) = _state.update { it.copy(cwd = v) }
    fun onLoadId(v: String) = _state.update { it.copy(loadSessionId = v) }
    fun onAlwaysApprove(v: Boolean) = _state.update { it.copy(alwaysApprove = v) }
    fun onBridgeUrl(v: String) = _state.update { it.copy(bridgeUrl = v) }
    fun onBridgeToken(v: String) = _state.update { it.copy(bridgeToken = v) }
    fun onBiometric(v: Boolean) {
        store.biometric = v
        _state.update { it.copy(biometric = v) }
    }
    fun onAutoScroll(v: Boolean) {
        store.autoScroll = v
        _state.update { it.copy(autoScroll = v) }
    }

    fun onTts(v: Boolean) {
        store.ttsEnabled = v
        _state.update { it.copy(ttsEnabled = v, speakingItemId = if (v) it.speakingItemId else null) }
        if (!v) {
            tts.stop()
            piper.stop()
        }
    }

    fun onTtsRate() {
        val next = dev.grokback.app.voice.SpeakLine.nextRate(store.ttsRate)
        store.ttsRate = next
        tts.rate = next
        _state.update { it.copy(ttsRate = next) }
    }

    fun onTtsVoice() {
        val voices = tts.listVoices()
        if (voices.isEmpty()) {
            tts.ensure()
            return
        }
        val names = listOf("") + voices.map { it.name }
        val i = names.indexOf(store.ttsVoice).let { if (it < 0) 0 else it }
        val next = names[(i + 1) % names.size]
        store.ttsVoice = next
        tts.preferredVoice = next
        _state.update { it.copy(ttsVoice = next, ttsVoices = voices) }
    }

    fun previewTts() {
        val ru = _state.value.speechLocale.startsWith("ru")
        speakOut(if (ru) "Проверка речи." else "Grokback. Speech check.")
    }

    fun onHostStt(v: Boolean) {
        store.hostStt = v
        _state.update { it.copy(hostStt = v) }
    }

    fun onHostPiper(v: Boolean) {
        store.hostPiper = v
        _state.update { it.copy(hostPiper = v) }
        if (!v) piper.stop()
    }

    fun onListenAfterSpeak(v: Boolean) {
        store.listenAfterSpeak = v
        _state.update { it.copy(listenAfterSpeak = v) }
    }

    fun consumedListen() = _state.update { it.copy(listenArmed = false) }

    /** Explicit per-message read. Works even when Settings speak (auto) is off. Tap again to stop. */
    fun speakItem(id: String, text: String) {
        if (_state.value.speakingItemId == id) {
            tts.stop()
            piper.stop()
            _state.update { it.copy(speakingItemId = null) }
            return
        }
        val line = dev.grokback.app.voice.SpeakLine.forReadAloud(text)
        if (line.isBlank()) return
        noteSpeechLocale(line)
        _state.update { it.copy(speakingItemId = id) }
        speakOut(line) {
            _state.update { s ->
                if (s.speakingItemId == id) s.copy(speakingItemId = null) else s
            }
        }
    }

    fun onHostAudio(wav: ByteArray) {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                _state.update { it.copy(transcribing = false) }
                return@launch
            }
            _state.update { it.copy(transcribing = true) }
            val lang = when {
                s.speechLocale.startsWith("ru") -> "ru"
                s.speechLocale.startsWith("en") -> "en"
                else -> "auto"
            }
            val text = runCatching {
                bridge.transcribe(s.bridgeUrl, s.bridgeToken, wav, lang)
            }.getOrNull()
            _state.update { it.copy(transcribing = false) }
            if (!text.isNullOrBlank()) onVoiceFinal(text, true)
        }
    }

    private fun noteSpeechLocale(text: String) {
        val tag = dev.grokback.app.voice.SpeakLine.localeTag(text)
        if (tag.isNotEmpty()) _state.update { it.copy(speechLocale = tag) }
    }

    private fun applyHealth(h: dev.grokback.app.acp.BridgeClient.Health) {
        _state.update {
            it.copy(
                bridgeOk = h.ok,
                whisperAvailable = h.whisper,
                whisperModel = h.whisperModel,
                piperAvailable = h.piper,
                piperVoice = h.piperVoice,
            )
        }
    }

    private fun speakOut(text: String, then: (() -> Unit)? = null) {
        val s = _state.value
        val useHost = s.hostPiper && s.piperAvailable && s.bridgeUrl.isNotBlank() && s.bridgeToken.isNotBlank()
        if (!useHost) {
            tts.speak(text, then)
            return
        }
        tts.stop()
        piper.stop()
        val lang = if (dev.grokback.app.voice.SpeakLine.localeTag(text).startsWith("ru")) "ru" else "en"
        val scale = dev.grokback.app.voice.SpeakLine.lengthScale(s.ttsRate)
        viewModelScope.launch {
            val wav = runCatching {
                bridge.speak(s.bridgeUrl, s.bridgeToken, text, lang, scale)
            }.getOrNull()
            if (wav == null) {
                tts.speak(text, then)
            } else {
                withContext(Dispatchers.Main) { piper.play(wav, then) }
            }
        }
    }

    private fun speakNow(text: String, armMic: Boolean = false) {
        _state.update { it.copy(speakingItemId = null) }
        if (!_state.value.ttsEnabled) {
            if (armMic) _state.update { it.copy(listenArmed = true) }
            return
        }
        speakOut(text) {
            if (armMic) _state.update { it.copy(listenArmed = true) }
        }
    }
    fun openSettings() {
        tts.ensure()
        _state.update {
            it.copy(
                screen = Screen.Settings,
                updateError = null,
                ttsVoices = tts.listVoices(),
            )
        }
        checkAppUpdate()
    }
    fun closeSettings() {
        val s = _state.value
        val dest = if (store.workstreamsHome && s.sessionId != null) Screen.Session else Screen.Home
        _state.update { it.copy(screen = dest) }
    }

    fun onWorkstreamsHome(v: Boolean) {
        store.homeMode = if (v) "workstreams" else "sessions"
        _state.update { it.copy(homeMode = store.homeMode) }
        if (v) openHomeWorkstream() else {
            _state.update { it.copy(screen = Screen.Home) }
            refreshSessions()
        }
    }

    fun checkAppUpdate() {
        val s = _state.value
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
            _state.update { it.copy(updateError = "pair a bridge to check host apk") }
            return
        }
        viewModelScope.launch {
            val rel = runCatching { bridge.appLatest(s.bridgeUrl, s.bridgeToken) }
            _state.update {
                rel.fold(
                    onSuccess = { r ->
                        it.copy(
                            hostApp = r ?: it.hostApp,
                            updateError = if (r == null) "host apk check failed" else null,
                        )
                    },
                    onFailure = { e ->
                        it.copy(updateError = e.message ?: "host apk check failed")
                    },
                )
            }
        }
    }

    fun installHostApk(ctx: Context) {
        val s = _state.value
        val rel = s.hostApp ?: return
        if (!rel.available || rel.versionCode <= s.installedVersionCode) return
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return
        if (AppUpdate.needsUnknownSources(ctx)) {
            AppUpdate.openUnknownSources(ctx)
            _state.update { it.copy(updateError = "allow install unknown apps for grokback, then tap install again") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(updateBusy = true, updateError = null, updateBytes = 0, updateTotal = rel.size) }
            try {
                val dest = AppUpdate.cacheApk(appCtx)
                bridge.downloadApk(s.bridgeUrl, s.bridgeToken, dest) { written, total ->
                    _state.update { st -> st.copy(updateBytes = written, updateTotal = if (total > 0) total else st.updateTotal) }
                }
                val want = rel.sha256?.lowercase()?.takeIf { it.length == 64 }
                if (want != null) {
                    val got = AppUpdate.sha256(dest)
                    if (got != want) {
                        dest.delete()
                        _state.update { it.copy(updateBusy = false, updateError = "apk sha256 mismatch") }
                        return@launch
                    }
                }
                AppUpdate.promptInstall(ctx, dest)
                _state.update { it.copy(updateBusy = false) }
            } catch (e: Exception) {
                _state.update { it.copy(updateBusy = false, updateError = e.message ?: "download failed") }
            }
        }
    }
    fun onComposer(v: String) {
        val last = v.substringAfterLast(' ', v)
        val at = v == "@" || v.endsWith("@") || last.startsWith("@")
        _state.update {
            it.copy(
                composer = v,
                paletteOpen = v == "/",
                mcpPaletteOpen = at && v != "/",
            )
        }
        if (at) refreshMcp()
    }
    fun closePalette() = _state.update { it.copy(paletteOpen = false, mcpPaletteOpen = false) }

    fun pinMcp(name: String) {
        _state.update {
            val next = if (name in it.pinnedMcp) it.pinnedMcp else it.pinnedMcp + name
            val trimmed = it.composer.replace(Regex("""@\S*$"""), "").trimEnd()
            it.copy(pinnedMcp = next, composer = trimmed, mcpPaletteOpen = false)
        }
    }

    fun dropMcp(name: String) {
        _state.update { it.copy(pinnedMcp = it.pinnedMcp.filterNot { n -> n == name }) }
    }

    fun openMcpPalette() {
        refreshMcp()
        _state.update { it.copy(mcpPaletteOpen = true, paletteOpen = false) }
    }

    fun refreshMcp() {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return@launch
            val rows = runCatching { bridge.mcp(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            _state.update { it.copy(mcpServers = rows) }
        }
    }
    fun onFont(delta: Int) = _state.update {
        it.copy(fontSp = (it.fontSp + delta).coerceIn(13, 22))
    }
    fun onQuery(v: String) = _state.update { it.copy(sessionQuery = v) }
    fun onFilter(f: Filter) = _state.update { it.copy(filter = f) }
    fun onTab(t: SessionTab) {
        _state.update { it.copy(tab = t) }
        if (t == SessionTab.Plan) refreshPlan()
        if (t == SessionTab.Artifacts) refreshArtifacts()
    }
    fun startScan() = _state.update { it.copy(screen = Screen.Scan, error = null) }

    fun cancelScan() = _state.update { it.copy(screen = Screen.Pairing) }

    fun applyQr(raw: String) {
        val parsed = PairingQrParser.parse(raw)
        if (parsed == null) {
            _state.update { it.copy(screen = Screen.Pairing, error = "QR is not a grokback pairing payload") }
            return
        }
        _state.update {
            it.copy(
                hostName = parsed.hostName?.ifBlank { it.hostName } ?: it.hostName,
                wsUrl = parsed.wsUrl,
                secret = parsed.secret,
                bridgeUrl = parsed.bridgeUrl ?: it.bridgeUrl,
                bridgeToken = parsed.bridgeToken ?: it.bridgeToken,
                screen = Screen.Pairing,
                error = null,
            )
        }
        pair()
    }

    fun pair() {
        val s = _state.value
        if (s.wsUrl.isBlank() || s.secret.isBlank()) {
            _state.update { it.copy(error = "url and secret are required") }
            return
        }
        persistPairing()
        userDisconnect = false
        _state.update { it.copy(connecting = true, error = null, wsUrl = store.wsUrl) }
        viewModelScope.launch {
            try {
                ensureConnected()
                if (store.workstreamsHome) {
                    _state.update { it.copy(connecting = false, error = null) }
                    openHomeWorkstream()
                } else {
                    refreshSessions()
                    _state.update {
                        it.copy(connecting = false, screen = Screen.Home, error = null)
                    }
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(connecting = false, error = e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private fun persistPairing() {
        val s = _state.value
        store.hostName = s.hostName
        store.wsUrl = WsUrl.normalize(s.wsUrl)
        store.secret = s.secret
        store.cwd = s.cwd
        store.alwaysApprove = s.alwaysApprove
        store.bridgeUrl = s.bridgeUrl.trim()
        store.bridgeToken = s.bridgeToken
    }

    private suspend fun ensureConnected() {
        if (client.connected) return
        client.connect(store.wsUrl, store.secret)
        val init = client.initialize()
        val agentName = init["agentInfo"]?.jsonObject
            ?.get("name")?.jsonPrimitive?.contentOrNull
        _state.update { it.copy(model = agentName ?: it.model) }
    }

    fun refreshSessions() {
        viewModelScope.launch {
            val s = _state.value
            val fromBridge = if (s.bridgeUrl.isNotBlank() && s.bridgeToken.isNotBlank()) {
                runCatching {
                    val h = bridge.healthInfo(s.bridgeUrl)
                    applyHealth(h)
                    if (h.ok) bridge.sessions(s.bridgeUrl, s.bridgeToken) else emptyList()
                }.getOrElse {
                    _state.update { st -> st.copy(bridgeOk = false, whisperAvailable = false) }
                    emptyList()
                }
            } else {
                emptyList()
            }
            val local = store.loadCache().map { it.toRef() }
            val merged = (fromBridge + local)
                .filter { it.kind != "subagent" }
                .distinctBy { it.id }
                .sortedByDescending { it.updatedAt }
            _state.update { it.copy(sessions = merged) }
            checkAppUpdate()
        }
    }

    fun beginCreate() = _state.update { it.copy(creating = true) }

    fun createSession() {
        val cwd = _state.value.cwd.trim()
        if (cwd.isEmpty()) {
            _state.update { it.copy(error = "cwd required") }
            return
        }
        store.cwd = cwd
        viewModelScope.launch {
            if (store.workstreamsHome) switchProject(cwd)
            else attachNew(cwd)
        }
    }

    fun openHomeWorkstream() {
        viewModelScope.launch { bootstrapHomeWorkstream() }
    }

    private fun sessionStatusOf(activity: TurnActivity): SessionStatus = when (activity) {
        TurnActivity.Idle -> SessionStatus.Idle
        TurnActivity.WaitingPermission -> SessionStatus.AwaitingPermission
        else -> SessionStatus.Running
    }

    fun focusWorkstreamAt(index: Int) {
        val list = _state.value.workstreams
        val ws = list.getOrNull(index) ?: return
        focusWorkstream(ws.id)
    }

    fun cycleWorkstream(delta: Int) {
        val list = _state.value.workstreams
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == _state.value.focusedWorkstreamId }
        val start = if (i < 0) 0 else i
        val n = Math.floorMod(start + delta, list.size)
        focusWorkstream(list[n].id)
    }

    fun focusWorkstream(id: String) {
        viewModelScope.launch {
            val s = _state.value
            val homeId = store.homeWorkstreamId.ifBlank { WorkstreamBind.HOME_ID }
            val acp = WorkstreamBind.acpForFocus(
                id = id,
                listed = s.workstreams + s.bots,
                inMemory = acpByStream,
                lastSessionId = store.lastSessionId,
                homeId = homeId,
            )
            if (acp == null) {
                attachUnboundWorkstream(id)
                return@launch
            }
            val ws = s.workstreams.find { it.id == id }
            val cwd = cwdByStream[id] ?: ws?.cwd ?: s.cwd
            followJob?.cancel()
            flushBuffers()
            startReplay()
            val cursor = cursorByAcp[acp]
            val turn = turnByAcp[acp] ?: TurnActivity.Idle
            _state.update {
                it.copy(
                    focusedWorkstreamId = id,
                    sessionId = acp,
                    cwd = cwd,
                    historyStart = cursor?.start ?: 0L,
                    hasOlder = (cursor?.start ?: 0L) > 0L,
                    pending = pendingByAcp[acp],
                    status = sessionStatusOf(turn),
                    activity = turn,
                    items = emptyList(),
                    model = ws?.model ?: it.model,
                    replaying = true,
                )
            }
            acpByStream[id] = acp
            cwdByStream[id] = cwd
            bindWorkstreamAcp(id, acp)
            val jsonlAt = replayLatestPage(acp)
            if (jsonlAt != null) cursorByAcp[acp] = jsonlAt
            val resumeErr = resumeAcp(acp, cwd)
            finishReplay(followFrom = jsonlAt?.after, historyStart = jsonlAt?.start)
            if (resumeErr != null) system("resume: $resumeErr")
        }
    }

    fun startParallel() {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                _state.update { it.copy(error = "bridge required for parallel") }
                return@launch
            }
            val parent = s.focusedWorkstreamId ?: "home"
            val created = bridge.parallel(s.bridgeUrl, s.bridgeToken, parent)
                ?: run {
                    _state.update { it.copy(error = "parallel cap or create failed") }
                    return@launch
                }
            val wsId = created["id"]?.jsonPrimitive?.contentOrNull ?: return@launch
            val cwd = created["cwd"]?.jsonPrimitive?.contentOrNull ?: s.cwd
            val name = created["name"]?.jsonPrimitive?.contentOrNull ?: "p2"
            _state.update { it.copy(focusedWorkstreamId = wsId) }
            ensureConnected()
            val ns = client.newSession(cwd, yoloMode = s.alwaysApprove)
            acpByStream[wsId] = ns.sessionId
            cwdByStream[wsId] = cwd
            bindWorkstreamAcp(wsId, ns.sessionId)
            val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            _state.update { it.copy(workstreams = listed, focusedWorkstreamId = wsId) }
            enterSession(ns.sessionId, cwd, title = name)
        }
    }

    fun beginBotDraft() {
        _state.update { it.copy(composer = "/bot ", paletteOpen = false) }
    }

    fun startBot(raw: String) {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                _state.update { it.copy(error = "bridge required for bots") }
                return@launch
            }
            val spec = raw.trim().removePrefix("/bot").trim()
            val name = spec.substringBefore('|').trim()
            val desc = spec.substringAfter('|', "").trim().ifBlank { null }
            if (name.isEmpty()) {
                _state.update { it.copy(error = "usage: /bot Name | job") }
                return@launch
            }
            val created = bridge.createBot(s.bridgeUrl, s.bridgeToken, name, desc)
                ?: run {
                    _state.update { it.copy(error = "bot create failed (duplicate or cap)") }
                    return@launch
                }
            val wsId = created["id"]?.jsonPrimitive?.contentOrNull ?: return@launch
            val cwd = created["cwd"]?.jsonPrimitive?.contentOrNull ?: s.cwd
            val live = created["live"]?.jsonPrimitive?.booleanOrNull ?: true
            val profile = created["agentProfile"]?.jsonPrimitive?.contentOrNull
            refreshBots()
            if (!live) {
                _state.update { it.copy(error = "bot $name parked (live cap). /bots then open.") }
                openBots()
                return@launch
            }
            _state.update { it.copy(focusedWorkstreamId = wsId) }
            ensureConnected()
            val ns = client.newSession(cwd, yoloMode = s.alwaysApprove, agentProfile = profile)
            acpByStream[wsId] = ns.sessionId
            cwdByStream[wsId] = cwd
            bindWorkstreamAcp(wsId, ns.sessionId)
            val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            _state.update { it.copy(workstreams = listed, focusedWorkstreamId = wsId, screen = Screen.Session) }
            enterSession(ns.sessionId, cwd, title = name)
        }
    }

    private suspend fun attachUnboundWorkstream(id: String) {
        val s = _state.value
        if (s.bridgeUrl.isBlank()) return
        val activated = runCatching { bridge.activateWorkstream(s.bridgeUrl, s.bridgeToken, id) }.getOrNull()
        if (activated == null) {
            _state.update { it.copy(error = "cannot activate bot (live cap)") }
            return
        }
        val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
        val bots = runCatching { bridge.bots(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
        _state.update { it.copy(workstreams = listed, bots = bots) }
        val ws = (listed + bots).find { it.id == id } ?: return
        val existing = ws.acpSessionId
        if (!existing.isNullOrBlank()) {
            acpByStream[id] = existing
            cwdByStream[id] = ws.cwd
            _state.update { it.copy(focusedWorkstreamId = id, screen = Screen.Session) }
            attachLoad(existing, ws.cwd, ws.name)
            return
        }
        ensureConnected()
        _state.update { it.copy(focusedWorkstreamId = id) }
        val ns = client.newSession(ws.cwd, yoloMode = s.alwaysApprove, agentProfile = ws.agentProfile)
        acpByStream[id] = ns.sessionId
        cwdByStream[id] = ws.cwd
        bindWorkstreamAcp(id, ns.sessionId)
        val listed2 = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(listed)
        _state.update { it.copy(workstreams = listed2, screen = Screen.Session) }
        enterSession(ns.sessionId, ws.cwd, title = ws.name)
    }

    fun openBots() {
        _state.update { it.copy(screen = Screen.Bots) }
        refreshBots()
    }

    fun refreshBots() {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank()) return@launch
            val bots = runCatching { bridge.bots(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            _state.update { it.copy(bots = bots) }
        }
    }

    fun closeBots() {
        val dest = if (_state.value.sessionId != null) Screen.Session else Screen.Home
        _state.update { it.copy(screen = dest) }
    }

    fun createRoutine(interval: String, prompt: String) {
        viewModelScope.launch {
            val s = _state.value
            val wsId = s.focusedWorkstreamId ?: "home"
            if (s.bridgeUrl.isBlank()) {
                _state.update { it.copy(error = "bridge required for routines") }
                return@launch
            }
            val created = bridge.createRoutine(s.bridgeUrl, s.bridgeToken, wsId, prompt, interval)
            if (created == null) {
                _state.update { it.copy(error = "routine failed (interval min 60s)") }
                return@launch
            }
            system("routine ${created["id"]?.jsonPrimitive?.contentOrNull} every $interval")
            _state.update { it.copy(nextRoutineHint = "every $interval") }
        }
    }

    private fun ensureHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = viewModelScope.launch {
            while (store.workstreamsHome) {
                delay(5_000)
                val s = _state.value
                if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) continue
                for ((ws, acp) in acpByStream) {
                    val running = turnByAcp[acp].let {
                        it != null && it != TurnActivity.Idle
                    }
                    runCatching {
                        bridge.heartbeat(
                            s.bridgeUrl,
                            s.bridgeToken,
                            ws,
                            if (running) "running" else "idle",
                        )
                    }
                }
                drainDueRoutines()
            }
        }
    }

    private suspend fun drainDueRoutines() {
        val s = _state.value
        if (s.status == SessionStatus.Running) return
        val due = runCatching { bridge.dueRoutines(s.bridgeUrl, s.bridgeToken) }.getOrNull()
            ?: return
        val first = due.firstOrNull() as? JsonObject ?: return
        val rid = first["id"]?.jsonPrimitive?.contentOrNull ?: return
        val prompt = first["prompt"]?.jsonPrimitive?.contentOrNull ?: return
        val wsId = first["workstreamId"]?.jsonPrimitive?.contentOrNull ?: return
        val sid = acpByStream[wsId] ?: return
        val claimed = bridge.claimRoutine(s.bridgeUrl, s.bridgeToken, rid) ?: return
        pendingRoutineId = claimed["id"]?.jsonPrimitive?.contentOrNull ?: rid
        KeepAliveService.start(appCtx, "routine $rid", workstreamId = wsId, acpSessionId = sid, high = true)
        if (s.focusedWorkstreamId != wsId) {
            _state.update { it.copy(focusedWorkstreamId = wsId, sessionId = sid) }
        }
        dispatchPrompt(sid, prompt)
    }

    private suspend fun switchProject(cwd: String) {
        val s = _state.value
        if (s.bridgeUrl.isNotBlank() && s.bridgeToken.isNotBlank()) {
            for (ws in s.workstreams.filter { it.id.isNotBlank() }) {
                runCatching { bridge.archiveWorkstream(s.bridgeUrl, s.bridgeToken, ws.id) }
            }
            store.homeWorkstreamId = ""
        }
        store.lastSessionId = ""
        store.cwd = cwd
        bootstrapHomeWorkstream()
    }

    private suspend fun bootstrapHomeWorkstream() {
        val s = _state.value
        val cwd = store.cwd.ifBlank { s.cwd }
        _state.update { it.copy(connecting = true, error = null) }
        try {
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                // Mode A: one implicit home, no catalog.
                val last = store.lastSessionId
                if (last.isNotBlank()) attachLoad(last, cwd, "home")
                else attachNew(cwd.ifBlank { System.getProperty("user.home") ?: "/" })
                _state.update {
                    it.copy(
                        focusedWorkstreamId = "home",
                        homeMode = store.homeMode,
                    )
                }
                return
            }
            val h = runCatching { bridge.healthInfo(s.bridgeUrl) }.getOrDefault(
                dev.grokback.app.acp.BridgeClient.Health(false),
            )
            applyHealth(h)
            if (!h.ok) {
                val last = store.lastSessionId
                if (last.isNotBlank()) attachLoad(last, cwd, "home")
                else attachNew(cwd.ifBlank { System.getProperty("user.home") ?: "/" })
                return
            }
            val boot = try {
                bridge.bootstrapHome(s.bridgeUrl, s.bridgeToken, cwd.ifBlank { null })
                    ?: throw IllegalStateException("bootstrap home failed")
            } catch (e: dev.grokback.app.acp.BridgeHttpException) {
                if (e.code == 401) {
                    throw IllegalStateException("bridge token rejected (401) · scan QR again")
                }
                throw IllegalStateException("bootstrap home failed: ${e.message}")
            }
            val wsId = boot["id"]?.jsonPrimitive?.contentOrNull ?: "home"
            val bootCwd = boot["cwd"]?.jsonPrimitive?.contentOrNull ?: cwd
            val acp = boot["acpSessionId"]?.jsonPrimitive?.contentOrNull?.ifBlank { null }
            store.homeWorkstreamId = wsId
            val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            val mcps = runCatching { bridge.mcp(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    focusedWorkstreamId = wsId,
                    workstreams = listed,
                    cwd = bootCwd,
                    mcpServers = mcps,
                )
            }
            val homeId = store.homeWorkstreamId.ifBlank { wsId }
            val bound = acp ?: WorkstreamBind.acpForFocus(
                id = wsId,
                listed = listed,
                inMemory = acpByStream,
                lastSessionId = store.lastSessionId,
                homeId = homeId,
            )
            when {
                bound != null -> {
                    bindWorkstreamAcp(wsId, bound)
                    attachLoad(bound, bootCwd, "home")
                }
                else -> {
                    ensureConnected()
                    val created = client.newSession(
                        bootCwd,
                        yoloMode = _state.value.alwaysApprove,
                        agentProfile = if (isLifeCwd(bootCwd)) "life" else null,
                    )
                    store.lastSessionId = created.sessionId
                    store.homeWorkstreamId = wsId
                    bindWorkstreamAcp(wsId, created.sessionId)
                    enterSession(created.sessionId, bootCwd, title = "home")
                }
            }
        } catch (e: Exception) {
            _state.update { it.copy(connecting = false, error = e.message ?: "home workstream failed") }
        }
    }

    fun openSession(ref: SessionRef) {
        viewModelScope.launch { attachLoad(ref.id, ref.cwd, ref.title) }
    }

    private suspend fun attachNew(cwd: String) {
        _state.update { it.copy(connecting = true, error = null, items = emptyList(), pending = null) }
        try {
            ensureConnected()
            val created = client.newSession(
                cwd,
                yoloMode = _state.value.alwaysApprove,
                agentProfile = if (isLifeCwd(cwd)) "life" else null,
            )
            enterSession(created.sessionId, cwd, title = cwd.substringAfterLast('/'))
        } catch (e: Exception) {
            _state.update { it.copy(connecting = false, error = e.message ?: "new session failed") }
        }
    }

    private suspend fun attachLoad(id: String, cwd: String, title: String) {
        val s = _state.value
        startReplay()
        enterSession(id, cwd.ifBlank { s.cwd }, title, replaying = true)
        try {
            if (s.bridgeUrl.isNotBlank() && s.bridgeToken.isNotBlank()) {
                runCatching { bridge.attach(s.bridgeUrl, s.bridgeToken, id) }
            }
            val jsonlAt = replayLatestPage(id)
            ensureConnected()
            val cwdAbs = cwd.ifBlank { s.cwd }
            // Always resume. session/load streams the whole transcript over
            // ACP (home's updates.jsonl is 100MB+) and freezes the first frame.
            val resumeErr = resumeAcp(id, cwdAbs)
            if (resumeErr != null && jsonlAt == null) {
                runCatching { client.loadSession(id, cwdAbs) }
            }
            finishReplay(followFrom = jsonlAt?.after, historyStart = jsonlAt?.start)
            if (resumeErr != null) system("resume: $resumeErr")
        } catch (e: Exception) {
            replaying = false
            synchronized(replayGate) { replayItems.clear() }
            _state.update {
                it.copy(
                    connecting = false,
                    replaying = false,
                    status = SessionStatus.Idle,
                    error = e.message ?: "load failed",
                )
            }
        }
    }

    private fun enterSession(id: String, cwd: String, title: String, replaying: Boolean = false) {
        val homeId = store.homeWorkstreamId.ifBlank { WorkstreamBind.HOME_ID }
        val wsId = _state.value.focusedWorkstreamId ?: homeId
        store.lastSessionId = WorkstreamBind.lastSessionAfterEnter(
            wsId,
            id,
            store.lastSessionId,
            homeId,
        )
        store.cwd = cwd
        acpByStream[wsId] = id
        cwdByStream[wsId] = cwd
        store.upsertCache(CachedSession(id, title.ifBlank { id.take(8) }, cwd, System.currentTimeMillis(), _state.value.model))
        KeepAliveService.start(appCtx, "session ${id.take(8)}", workstreamId = wsId, acpSessionId = id)
        ensureHeartbeat()
        checkAppUpdate()
        _state.update {
            it.copy(
                connecting = false,
                replaying = replaying,
                screen = Screen.Session,
                sessionId = id,
                cwd = cwd,
                status = if (replaying) SessionStatus.Running else SessionStatus.Idle,
                creating = false,
                tab = SessionTab.Transcript,
                artifacts = emptyList(),
                preview = null,
                planTodos = emptyList(),
                planMd = "",
                planMode = "",
                items = when {
                    replaying -> emptyList()
                    it.sessionId == id -> it.items
                    else -> emptyList()
                },
            )
        }
        if (!replaying) {
            system("attached $id · following host")
            refreshArtifacts()
            refreshContext()
            flushQueue()
            startFollow(id)
            viewModelScope.launch { bindWorkstreamAcp(wsId, id) }
        }
    }

    private suspend fun bindWorkstreamAcp(wsId: String, acp: String) {
        if (wsId.isBlank() || acp.isBlank()) return
        acpByStream[wsId] = acp
        val s = _state.value
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return
        if (s.workstreams.find { it.id == wsId }?.acpSessionId == acp) return
        val patched = runCatching {
            bridge.patchWorkstream(s.bridgeUrl, s.bridgeToken, wsId, acpSessionId = acp)
        }.getOrNull()
        if (patched == null) {
            android.util.Log.w("grokback", "workstream_bind_failed $wsId")
            return
        }
        val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(s.workstreams)
        _state.update { it.copy(workstreams = listed) }
    }

    fun backToList() {
        if (store.workstreamsHome) {
            openArchives()
            return
        }
        followJob?.cancel()
        KeepAliveService.stop(appCtx)
        _state.update {
            it.copy(screen = Screen.Home, sessionId = null, pending = null, preview = null)
        }
        refreshSessions()
    }

    fun openArchives() {
        _state.update { it.copy(screen = Screen.Archives) }
        refreshArchives()
    }

    fun openKnowledge() {
        _state.update { it.copy(screen = Screen.Knowledge) }
        refreshKnowledge()
    }

    fun closeKnowledge() {
        val dest = if (_state.value.sessionId != null) Screen.Session else Screen.Home
        _state.update { it.copy(screen = dest) }
    }

    fun onKnowledgeQuery(q: String) {
        _state.update { it.copy(knowledgeQuery = q) }
        refreshKnowledge()
    }

    fun refreshKnowledge() {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return@launch
            val q = s.knowledgeQuery.ifBlank { s.topicLine ?: s.cwd }
            val hits = runCatching {
                bridge.knowledgeSearch(s.bridgeUrl, s.bridgeToken, q, s.cwd)
            }.getOrDefault(emptyList())
            _state.update { it.copy(knowledgeHits = hits) }
        }
    }

    fun pinKnowledge(hit: KnowledgeHit) {
        val id = hit.path.substringAfterLast('/').substringBeforeLast('.')
        if (id.isBlank()) return
        setTopic(id, hit.title)
        closeKnowledge()
    }

    fun setTopic(id: String, label: String? = null) {
        val s = _state.value
        val ws = s.focusedWorkstreamId ?: return
        viewModelScope.launch {
            if (s.bridgeUrl.isNotBlank() && s.bridgeToken.isNotBlank()) {
                runCatching {
                    bridge.patchWorkstream(
                        s.bridgeUrl,
                        s.bridgeToken,
                        ws,
                        topicId = id,
                        topicLabel = label ?: id,
                    )
                }
            }
            injectedTopicByStream.remove(ws)
            val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }
                .getOrDefault(s.workstreams)
                .map { w ->
                    if (w.id == ws) w.copy(topicId = id, topicLabel = label ?: id) else w
                }
            _state.update { it.copy(workstreams = listed) }
        }
    }

    fun onArchiveQuery(q: String) {
        _state.update { it.copy(archiveQuery = q) }
        refreshArchives()
    }

    fun refreshArchives() {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                _state.update { it.copy(archives = emptyList(), error = "bridge required for archives") }
                return@launch
            }
            val hits = runCatching {
                bridge.archives(s.bridgeUrl, s.bridgeToken, q = s.archiveQuery, limit = 40)
            }.getOrDefault(emptyList())
            _state.update { it.copy(archives = hits, error = null) }
        }
    }

    fun openArchive(hit: ArchiveHit) {
        viewModelScope.launch {
            val s = _state.value
            val existing = s.workstreams.find { it.acpSessionId == hit.sessionId }
            if (existing != null) {
                _state.update { it.copy(screen = Screen.Session) }
                focusWorkstream(existing.id)
                return@launch
            }
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                attachLoad(hit.sessionId, hit.cwd, hit.summary.ifBlank { "archive" })
                return@launch
            }
            val parent = s.focusedWorkstreamId ?: "home"
            val created = bridge.parallel(s.bridgeUrl, s.bridgeToken, parent)
                ?: run {
                    _state.update { it.copy(error = "could not open archive as workstream") }
                    return@launch
                }
            val wsId = created["id"]?.jsonPrimitive?.contentOrNull ?: return@launch
            acpByStream[wsId] = hit.sessionId
            cwdByStream[wsId] = hit.cwd
            bindWorkstreamAcp(wsId, hit.sessionId)
            val listed = runCatching { bridge.workstreams(s.bridgeUrl, s.bridgeToken) }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    workstreams = listed,
                    focusedWorkstreamId = wsId,
                    screen = Screen.Session,
                )
            }
            attachLoad(hit.sessionId, hit.cwd, hit.summary.ifBlank { "archive" })
        }
    }

    fun closeArchives() {
        val s = _state.value
        val dest = if (s.sessionId != null) Screen.Session else Screen.Home
        _state.update { it.copy(screen = dest) }
        if (dest == Screen.Home && store.workstreamsHome) openHomeWorkstream()
    }

    fun disconnect() {
        userDisconnect = true
        reconnectJob?.cancel()
        followJob?.cancel()
        promptJob?.cancel()
        KeepAliveService.stop(appCtx)
        client.disconnect("user")
        _state.update {
            it.copy(
                screen = Screen.Pairing,
                sessionId = null,
                status = SessionStatus.Unknown,
                pending = null,
                reconnecting = false,
            )
        }
    }

    fun forgetHost() {
        store.forget()
        disconnect()
        _state.update {
            it.copy(secret = "", loadSessionId = "", bridgeToken = "", sessions = emptyList())
        }
    }

    fun send() {
        val s = _state.value
        val text = s.composer.trim()
        val sessionId = s.sessionId ?: return
        val hasAtt = s.attachments.isNotEmpty()
        if ((text.isEmpty() && !hasAtt) || s.status == SessionStatus.Running) return
        if (text.startsWith("/") && text.length > 1 && !hasAtt) {
            if (runClientCommand(text)) {
                _state.update { it.copy(composer = "", paletteOpen = false) }
                return
            }
        }
        if (!client.connected) {
            store.queuedPrompt = text
            _state.update { it.copy(composer = "", error = "offline · queued one prompt") }
            return
        }
        listenAfterTurn = voiceTouched && store.listenAfterSpeak
        voiceTouched = false
        noteSpeechLocale(text)
        dispatchPrompt(sessionId, text)
    }

    fun queueAttachment(uri: Uri) {
        viewModelScope.launch {
            val att = withContext(Dispatchers.IO) { readAttachment(uri) } ?: return@launch
            _state.update { it.copy(attachments = it.attachments + att) }
        }
    }

    fun dropAttachment(id: String) {
        _state.update { it.copy(attachments = it.attachments.filterNot { a -> a.id == id }) }
    }

    private fun readAttachment(uri: Uri): PromptAttachment? {
        val cr = appCtx.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        var name = "file"
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
        }
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.isEmpty()) return null
        return PromptAttachment(
            id = UUID.randomUUID().toString(),
            name = name,
            mime = mime,
            bytes = bytes,
        )
    }

    private fun flushQueue() {
        val q = store.queuedPrompt
        val sid = _state.value.sessionId ?: return
        if (q.isBlank()) return
        store.queuedPrompt = ""
        dispatchPrompt(sid, q)
    }

    private fun dispatchPrompt(sessionId: String, text: String) {
        flushBuffers()
        assistantId = null
        thoughtId = null
        val pendingAtt = _state.value.attachments
        val pins = _state.value.pinnedMcp
        val label = buildString {
            pins.forEach { append("@$it ") }
            if (text.isNotEmpty()) append(text)
            pendingAtt.forEach { a ->
                if (isNotEmpty()) append('\n')
                append("attached ${a.name}")
            }
        }
        append(
            TranscriptItem(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                kind = TranscriptKind.User,
                createdAt = now(),
                payload = TranscriptPayload.Text(label.ifBlank { "(attachment)" }),
            ),
        )
        _state.update {
            it.copy(
                composer = "",
                attachments = emptyList(),
                pinnedMcp = emptyList(),
                status = SessionStatus.Running,
                paletteOpen = false,
                mcpPaletteOpen = false,
            )
        }
        markActivity(
            if (text.trimStart().startsWith("/compact")) {
                TurnActivity.Compacting
            } else {
                TurnActivity.Thinking
            },
        )
        KeepAliveService.start(appCtx, "running")
        promptJob = viewModelScope.launch {
            try {
                val pack = preparePromptBlocks(pendingAtt)
                val hint = if (pins.isEmpty()) {
                    ""
                } else {
                    "[Grokback] Prefer MCP server(s): ${pins.joinToString(", ")}. Use those tools if they help this turn. If a named server is disabled on the host, say so instead of inventing tools."
                }
                val extraText = listOf(hint, text, pack.notes).filter { it.isNotBlank() }.joinToString("\n\n")
                try {
                    client.prompt(sessionId, extraText, extraBlocks = pack.blocks)
                } catch (e: AcpException) {
                    if (!e.unknownSession) throw e
                    val cwd = _state.value.cwd
                    val again = resumeAcp(sessionId, cwd)
                    if (again != null) throw e
                    client.prompt(sessionId, extraText, extraBlocks = pack.blocks)
                }
            } catch (e: Exception) {
                val msg = e.message ?: "prompt failed"
                if (!isNoiseDisconnect(msg)) system(msg)
                _state.update { it.copy(status = SessionStatus.Idle) }
                markActivity(TurnActivity.Idle)
            }
        }
    }

    /** `session/resume` so the id is resident. Null on success. */
    private suspend fun resumeAcp(sessionId: String, cwd: String): String? {
        if (sessionId.isBlank()) return "no session"
        return try {
            ensureConnected()
            client.resumeSession(sessionId, cwd.ifBlank { _state.value.cwd })
            null
        } catch (e: Exception) {
            e.message ?: "resume failed"
        }
    }

    private data class PromptPack(val blocks: List<JsonObject>, val notes: String)

    private suspend fun preparePromptBlocks(atts: List<PromptAttachment>): PromptPack {
        if (atts.isEmpty()) return PromptPack(emptyList(), "")
        val s = _state.value
        val out = mutableListOf<JsonObject>()
        val notes = StringBuilder()
        val inlineMax = 3 * 1024 * 1024
        for (a in atts) {
            val bytes = a.bytes ?: continue
            val inlineImage = a.isImage && bytes.size <= inlineMax
            if (inlineImage) {
                out += buildJsonObject {
                    put("type", "image")
                    put("mimeType", a.mime)
                    put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
                continue
            }
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
                system("bridge required to upload ${a.name}")
                continue
            }
            val uploaded = bridge.upload(s.bridgeUrl, s.bridgeToken, a.name, a.mime, bytes)
            val path = uploaded?.get("path")?.jsonPrimitive?.contentOrNull
            if (path.isNullOrBlank()) {
                system("upload failed for ${a.name}")
                continue
            }
            if (notes.isNotEmpty()) notes.append('\n')
            notes.append("Attached file saved on host: $path")
            out += buildJsonObject {
                put("type", "resource_link")
                put("uri", "file://$path")
                put("name", a.name)
                put("mimeType", a.mime)
            }
        }
        return PromptPack(out, notes.toString())
    }

    fun cancelTurn() {
        val id = _state.value.sessionId ?: return
        client.cancel(id)
        _state.update { it.copy(status = SessionStatus.Idle) }
        markActivity(TurnActivity.Idle)
        system("cancel sent")
    }

    fun openContextSheet() {
        _state.update { it.copy(contextSheetOpen = true) }
        refreshContext()
    }

    fun closeContextSheet() {
        _state.update { it.copy(contextSheetOpen = false) }
    }

    fun runSlash(cmd: SlashCommand) {
        when (cmd.source) {
            "client" -> {
                runClientCommand("/${cmd.name}")
                _state.update { it.copy(paletteOpen = false, composer = "") }
            }
            else -> {
                _state.update { it.copy(composer = "/${cmd.name} ", paletteOpen = false) }
            }
        }
    }

    private fun runClientCommand(raw: String): Boolean {
        val name = raw.trim().removePrefix("/").substringBefore(' ').lowercase()
        return when (name) {
            "cancel", "stop" -> { cancelTurn(); true }
            "new" -> {
                if (store.workstreamsHome) {
                    beginCreate()
                    _state.update { it.copy(screen = Screen.Home, error = null) }
                } else {
                    backToList()
                    beginCreate()
                }
                true
            }
            "parallel" -> { startParallel(); true }
            "project" -> {
                beginCreate()
                _state.update { it.copy(screen = Screen.Home, error = null) }
                true
            }
            "sessions" -> { backToList(); true }
            "archives" -> { openArchives(); true }
            "knowledge" -> { openKnowledge(); true }
            "topic" -> {
                val rest = raw.trim().removePrefix("/topic").trim()
                if (rest.isEmpty()) openKnowledge() else setTopic(rest.substringBefore(' '), rest.substringAfter(' ', "").ifBlank { null })
                true
            }
            "life" -> {
                viewModelScope.launch { switchProject(lifeCwd()) }
                true
            }
            "bot" -> { startBot(raw); true }
            "bots" -> { openBots(); true }
            "mcp" -> { openMcpPalette(); true }
            "settings" -> { openSettings(); true }
            "loop" -> {
                val rest = raw.trim().removePrefix("/loop").trim()
                val interval = rest.substringBefore(' ')
                val prompt = rest.substringAfter(' ', "").trim()
                if (prompt.isEmpty()) {
                    _state.update { it.copy(error = "usage: /loop 1d prompt") }
                } else {
                    createRoutine(interval, prompt)
                }
                true
            }
            "compact" -> {
                val sid = _state.value.sessionId ?: return true
                dispatchPrompt(sid, raw)
                true
            }
            "context" -> {
                openContextSheet()
                true
            }
            else -> false
        }
    }

    fun decidePermission(optionId: String?) {
        val pending = _state.value.pending ?: return
        val id = rpcId(pending.requestId)
        client.respondPermission(id, optionId)
        _state.update {
            it.copy(
                pending = null,
                status = if (optionId == null) SessionStatus.Idle else SessionStatus.Running,
            )
        }
        markActivity(
            if (optionId == null) TurnActivity.Idle else TurnActivity.Tool,
            tool = pending.toolName,
        )
    }

    fun decidePlan(outcome: String) {
        val pending = _state.value.pendingPlan ?: return
        val result = when (outcome) {
            "approved" -> ExtMethodParse.approved()
            "abandoned" -> ExtMethodParse.abandoned()
            else -> {
                val feedback = _state.value.composer.trim()
                ExtMethodParse.planCancelled(feedback)
            }
        }
        client.respondExt(rpcId(pending.requestId), result)
        _state.update {
            it.copy(
                pendingPlan = null,
                composer = if (outcome == "changes") "" else it.composer,
            )
        }
    }

    fun answerQuestion(label: String) {
        val q = _state.value.pendingQuestion ?: return
        val cur = q.current ?: return
        val nextAnswers = q.answers + (cur.question to listOf(label))
        val nextIndex = q.index + 1
        if (nextIndex < q.questions.size) {
            _state.update {
                it.copy(pendingQuestion = q.copy(index = nextIndex, answers = nextAnswers))
            }
            return
        }
        client.respondExt(rpcId(q.requestId), ExtMethodParse.questionAccepted(nextAnswers))
        _state.update { it.copy(pendingQuestion = null) }
    }

    fun cancelQuestion() {
        val q = _state.value.pendingQuestion ?: return
        client.respondExt(rpcId(q.requestId), ExtMethodParse.questionCancelled())
        _state.update { it.copy(pendingQuestion = null) }
    }

    private fun rpcId(raw: String): JsonElement = try {
        kotlinx.serialization.json.Json.parseToJsonElement(raw)
    } catch (_: Exception) {
        JsonPrimitive(raw)
    }

    private fun planPreview(text: String?): String {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return "(no plan.md body)"
        return t.lineSequence().take(12).joinToString("\n").take(800)
    }

    fun onVoiceFinal(text: String, isFinal: Boolean = false) {
        if (isFinal) noteSpeechLocale(text)
        val pending = _state.value.pending
        if (pending != null && isFinal) {
            when (text.trim().lowercase()) {
                "approve", "allow", "yes", "да", "одобрить", "разрешить" -> {
                    val allow = pending.options.firstOrNull {
                        it.kind.contains("allow_once") || it.optionId == "allow-once"
                    }
                    if (allow != null) {
                        decidePermission(allow.optionId)
                        return
                    }
                }
                "deny", "no", "нет", "отклонить" -> {
                    val deny = pending.options.firstOrNull {
                        it.kind.contains("reject") || it.optionId.contains("reject")
                    }
                    decidePermission(deny?.optionId)
                    return
                }
                "cancel", "отмена", "стоп" -> {
                    cancelTurn()
                    return
                }
            }
        }
        if (isFinal) voiceTouched = true
        onComposer(text)
    }

    fun toggleTool(itemId: String) {
        _state.update { st ->
            st.copy(
                items = st.items.map { item ->
                    if (item.id == itemId && item.payload is TranscriptPayload.Tool) {
                        item.copy(payload = item.payload.copy(expanded = !item.payload.expanded))
                    } else {
                        item
                    }
                },
            )
        }
    }

    fun togglePermExpand() {
        _state.update { st ->
            val p = st.pending ?: return@update st
            st.copy(pending = p.copy(expanded = !p.expanded))
        }
    }

    fun openArtifact(a: Artifact) {
        viewModelScope.launch {
            val s = _state.value
            if (s.bridgeUrl.isNotBlank() && s.bridgeToken.isNotBlank()) {
                val got = runCatching { bridge.artifactBytes(s.bridgeUrl, s.bridgeToken, a.path) }.getOrNull()
                if (got != null) {
                    val mime = got.first
                    val html = previewHtml(mime, got.second, a.path)
                    _state.update {
                        it.copy(preview = a.copy(html = html, mime = mime), tab = SessionTab.Artifacts)
                    }
                    return@launch
                }
            }
            _state.update { it.copy(preview = a.copy(html = "<pre>needs bridge to fetch\n${a.path}</pre>")) }
        }
    }

    fun closePreview() = _state.update { it.copy(preview = null) }

    fun saveArtifact(a: Artifact) {
        viewModelScope.launch {
            val got = pullArtifact(a, "saving") ?: return@launch
            val result = withContext(Dispatchers.IO) {
                ArtifactSave.saveToDownloads(appCtx, got.first, got.second, got.third)
            }
            noticeSave(result.message, result.uri, got.second)
        }
    }

    fun shareArtifact(a: Artifact) {
        viewModelScope.launch {
            val got = pullArtifact(a, "sharing") ?: return@launch
            val result = ArtifactSave.share(appCtx, got.first, got.second, got.third)
            noticeSave(result.message, result.uri, got.second)
        }
    }

    fun openSavedArtifact() {
        val s = _state.value
        val uri = s.artifactSaveUri?.let { android.net.Uri.parse(it) } ?: return
        val mime = s.artifactSaveMime.orEmpty()
        runCatching { ArtifactSave.open(appCtx, uri, mime) }
    }

    private fun noticeSave(message: String, uri: android.net.Uri?, mime: String) {
        _state.update {
            it.copy(
                artifactBusyPath = null,
                artifactSaveNotice = message,
                artifactSaveUri = uri?.toString(),
                artifactSaveMime = mime,
            )
        }
    }

    private suspend fun pullArtifact(
        a: Artifact,
        verb: String,
    ): Triple<String, String, ByteArray>? {
        val s = _state.value
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) {
            _state.update { it.copy(artifactSaveNotice = "needs bridge to fetch") }
            return null
        }
        _state.update {
            it.copy(
                artifactBusyPath = a.path,
                artifactSaveNotice = "$verb  ${a.title}…",
            )
        }
        val got = runCatching {
            bridge.artifactBytes(s.bridgeUrl, s.bridgeToken, a.path)
        }.getOrNull()
        if (got == null) {
            _state.update {
                it.copy(
                    artifactBusyPath = null,
                    artifactSaveNotice = "$verb failed · ${a.title}",
                )
            }
            return null
        }
        val name = ArtifactIndex.downloadName(a.path, a.title)
        return Triple(name, got.first, got.second)
    }

    private fun previewHtml(mime: String, bytes: ByteArray, path: String): String {
        val m = mime.lowercase()
        return when {
            m.contains("html") || m.contains("svg") -> String(bytes, Charsets.UTF_8)
            m.startsWith("image/") -> {
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                "<img src=\"data:$mime;base64,$b64\" style=\"max-width:100%\" />"
            }
            m.contains("markdown") || m.contains("text/plain") -> {
                val text = String(bytes, Charsets.UTF_8)
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                "<pre style=\"white-space:pre-wrap;font:13px monospace\">$text</pre>"
            }
            m.contains("pdf") ->
                "<pre style=\"white-space:pre-wrap;font:13px monospace\">PDF  ·  no in-app viewer yet\nuse save to put it in Downloads/Grokback\nor share to open in a PDF app\n\n$path</pre>"
            else -> "<pre>no in-app viewer for $mime\n$path</pre>"
        }
    }

    private fun refreshArtifacts() {
        viewModelScope.launch {
            val s = _state.value
            val sid = s.sessionId ?: return@launch
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return@launch
            val remote = runCatching {
                bridge.artifacts(s.bridgeUrl, s.bridgeToken, sid)
            }.getOrDefault(emptyList())
            val mapped = remote.mapNotNull { o ->
                val path = o["path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                Artifact(
                    id = path,
                    sessionId = sid,
                    path = path,
                    mime = o["mime"]?.jsonPrimitive?.contentOrNull ?: "text/html",
                    title = o["title"]?.jsonPrimitive?.contentOrNull ?: path.substringAfterLast('/'),
                    kind = ArtifactIndex.kindOf(
                        path,
                        o["kind"]?.jsonPrimitive?.contentOrNull,
                    ),
                    relative = o["relative"]?.jsonPrimitive?.contentOrNull ?: "",
                )
            }
            _state.update { st ->
                st.copy(artifacts = (mapped + st.artifacts).distinctBy { it.path })
            }
        }
    }

    private fun handleEvent(ev: AcpEvent) {
        when (ev) {
            is AcpEvent.Update -> applyUpdate(ev.sessionId, ev.update, ev.envelopeId)
            is AcpEvent.PermissionRequest -> {
                val tool = ev.toolCall
                val name = tool.str("title")
                    ?: tool.obj("_meta")?.obj("x.ai/tool")?.str("name")
                    ?: tool.str("kind")
                    ?: "tool"
                val summary = summarizeTool(tool)
                val perm = PendingPermission(
                    requestId = ev.requestId.toString(),
                    toolName = name,
                    summary = summary,
                    rawJson = tool.toString(),
                    options = ev.options.map { o ->
                        PermissionChoice(o.optionId, o.name, o.kind)
                    },
                )
                pendingByAcp[ev.sessionId] = perm
                turnByAcp[ev.sessionId] = TurnActivity.WaitingPermission
                val ws = acpByStream.entries.find { it.value == ev.sessionId }?.key
                KeepAliveService.start(
                    appCtx,
                    "Grok wants to run $name",
                    workstreamId = ws,
                    acpSessionId = ev.sessionId,
                    high = true,
                )
                val focused = ev.sessionId == _state.value.sessionId
                if (focused) {
                    markActivity(TurnActivity.WaitingPermission)
                    _state.update {
                        it.copy(status = SessionStatus.AwaitingPermission, pending = perm)
                    }
                    speakNow(
                        dev.grokback.app.voice.SpeakLine.forPermission(name),
                        armMic = store.listenAfterSpeak,
                    )
                }
            }
            is AcpEvent.PlanApprovalRequest -> {
                val row = PendingPlanApproval(
                    requestId = ev.requestId.toString(),
                    sessionId = ev.sessionId,
                    toolCallId = ev.toolCallId,
                    preview = planPreview(ev.planContent),
                )
                val focused = ev.sessionId.isBlank() || ev.sessionId == _state.value.sessionId
                if (focused) {
                    _state.update { it.copy(pendingPlan = row) }
                    KeepAliveService.start(
                        appCtx,
                        "Plan approval",
                        acpSessionId = ev.sessionId.ifBlank { null },
                        high = true,
                    )
                }
            }
            is AcpEvent.UserQuestionRequest -> {
                val row = PendingUserQuestion(
                    requestId = ev.requestId.toString(),
                    sessionId = ev.sessionId,
                    questions = ev.questions,
                )
                val focused = ev.sessionId.isBlank() || ev.sessionId == _state.value.sessionId
                if (focused) {
                    _state.update { it.copy(pendingQuestion = row) }
                }
            }
            is AcpEvent.PromptFinished -> {
                turnByAcp[ev.sessionId] = TurnActivity.Idle
                val wasRoutine = pendingRoutineId != null
                pendingRoutineId?.let { rid ->
                    pendingRoutineId = null
                    val st = _state.value
                    if (st.bridgeUrl.isNotBlank()) {
                        viewModelScope.launch {
                            runCatching {
                                bridge.completeRoutine(st.bridgeUrl, st.bridgeToken, rid, "ok")
                            }
                        }
                    }
                }
                if (ev.sessionId != _state.value.sessionId) return
                flushBuffers()
                _state.update {
                    val waiting = it.pending != null
                    it.copy(
                        status = if (waiting) SessionStatus.AwaitingPermission else SessionStatus.Idle,
                    )
                }
                if (_state.value.pending != null) {
                    markActivity(TurnActivity.WaitingPermission)
                } else {
                    markActivity(TurnActivity.Idle)
                }
                refreshContext()
                val last = _state.value.items.asReversed().firstOrNull { it.kind == TranscriptKind.Assistant }
                val body = (last?.payload as? TranscriptPayload.Text)?.text.orEmpty()
                runCatching {
                    dev.grokback.app.cover.LastReplyStore.publish(
                        appCtx,
                        _state.value.hostName.ifBlank { "grokback" },
                        dev.grokback.app.voice.SpeakLine.forReadAloud(body).ifBlank { "done" },
                    )
                }
                val line = if (wasRoutine) {
                    dev.grokback.app.voice.SpeakLine.forRoutine()
                } else {
                    dev.grokback.app.voice.SpeakLine.forTurn(body)
                }
                val arm = listenAfterTurn
                listenAfterTurn = false
                speakNow(line, armMic = arm)
            }
            is AcpEvent.Disconnected -> {
                _state.update { it.copy(pendingPlan = null, pendingQuestion = null) }
                if (!isNoiseDisconnect(ev.reason)) {
                    system("disconnected: ${ev.reason}")
                }
                _state.update { it.copy(status = SessionStatus.Unknown, connecting = false) }
                if (!userDisconnect && _state.value.sessionId != null) scheduleReconnect()
            }
            is AcpEvent.ProtocolError -> {
                if (!isNoiseDisconnect(ev.message)) system(ev.message)
            }
            is AcpEvent.Connected -> { }
        }
    }

    private fun scheduleReconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = viewModelScope.launch {
            var backoff = 1_000L
            _state.update { it.copy(reconnecting = true) }
            while (!userDisconnect) {
                try {
                    delay(backoff)
                    val s = _state.value
                    val sid = s.sessionId ?: break
                    client.connect(store.wsUrl, store.secret)
                    client.initialize()
                    val streams = acpByStream.toList()
                    if (streams.isEmpty()) {
                        runCatching { client.resumeSession(sid, s.cwd) }
                    } else {
                        for ((ws, acp) in streams) {
                            val cwd = cwdByStream[ws] ?: s.cwd
                            runCatching { client.resumeSession(acp, cwd) }
                        }
                    }
                    _state.update { it.copy(reconnecting = false, status = SessionStatus.Idle, error = null) }
                    system("reattached")
                    flushQueue()
                    return@launch
                } catch (_: Exception) {
                    backoff = min(backoff * 2, 30_000L)
                }
            }
            _state.update { it.copy(reconnecting = false) }
        }
    }

    private fun applyUpdate(sessionId: String, update: JsonObject, envelopeId: String? = null) {
        val kind = update.str("sessionUpdate") ?: return
        if (sessionId != _state.value.sessionId) {
            if (kind.contains("chunk") || kind.contains("tool")) {
                turnByAcp[sessionId] = TurnActivity.Responding
            }
            return
        }
        // User prompts must not be eaten by a prior empty/echo chunk with the
        // same eventId (live ACP). Dedup is by text below.
        if (kind != "user_message_chunk") {
            val eid = eventId(update) ?: envelopeId
            if (eid != null && seenBefore(eid)) return
        }
        when (kind) {
            "agent_message_chunk" -> {
                noteTokens(update)
                markActivity(TurnActivity.Responding)
                val text = chunkText(update) ?: return
                val last = currentItems().lastOrNull()
                if (last?.kind != TranscriptKind.Assistant || last.id != assistantId) {
                    flushBuffers()
                    assistantId = null
                }
                pendingText.append(text)
                maybeFlushAssistant(sessionId)
            }
            "agent_thought_chunk" -> {
                noteTokens(update)
                if (!replaying) {
                    val cur = _state.value.activity
                    if (cur == TurnActivity.Idle ||
                        cur == TurnActivity.Thinking ||
                        cur == TurnActivity.Retrying
                    ) {
                        markActivity(TurnActivity.Thinking)
                    }
                }
            }
            "user_message_chunk" -> {
                val text = chunkText(update) ?: return
                flushBuffers()
                assistantId = null
                thoughtId = null
                // TUI hideFromGrokback is echo-suppression for the host pager.
                // The phone still needs the prompt. Only drop system/monitor noise.
                if (text.isBlank() || hiddenUserEcho(text)) return
                val last = currentItems().lastOrNull()
                if (last?.kind == TranscriptKind.User) {
                    val prev = (last.payload as? TranscriptPayload.Text)?.text.orEmpty()
                    if (isDuplicateUser(prev, text)) return
                }
                append(
                    TranscriptItem(
                        id = UUID.randomUUID().toString(),
                        sessionId = sessionId,
                        kind = TranscriptKind.User,
                        createdAt = now(),
                        payload = TranscriptPayload.Text(text),
                    ),
                )
            }
            "tool_call",
            "tool_call_update",
            -> {
                noteTokens(update)
                if (kind == "tool_call") {
                    markActivity(TurnActivity.Tool, tool = update.str("title") ?: "tool")
                }
                harvestArtifact(sessionId, update)
            }
            "available_commands_update" -> {
                val cmds = (update["availableCommands"] as? JsonArray)
                    ?: (update["commands"] as? JsonArray)
                if (cmds != null) {
                    val parsed = cmds.mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        val name = o.str("name") ?: return@mapNotNull null
                        SlashCommand(
                            name = name.removePrefix("/"),
                            source = "agent",
                            description = o.str("description") ?: "",
                        )
                    }
                    _state.update { it.copy(commands = clientCommands() + parsed) }
                }
            }
            "plan" -> {
                val todos = PlanParse.todosFromUpdate(update)
                _state.update { it.copy(planTodos = todos) }
            }
            "turn_completed" -> {
                flushBuffers()
                assistantId = null
                thoughtId = null
                noteTokens(update)
                val usage = update.obj("usage")
                val used = usage?.long("totalTokens") ?: update.long("totalTokens")
                if (!replaying) {
                    _state.update {
                        it.copy(
                            status = SessionStatus.Idle,
                            tokensUsed = used ?: it.tokensUsed,
                        )
                    }
                    markActivity(TurnActivity.Idle)
                    refreshContext()
                }
            }
            "auto_compact_started" -> {
                noteTokens(update)
                val used = update.long("tokensUsed") ?: update.long("tokens_used")
                val total = update.long("contextWindow") ?: update.long("context_window")
                if (used != null || total != null) {
                    _state.update {
                        it.copy(
                            tokensUsed = used ?: it.tokensUsed,
                            tokensTotal = total ?: it.tokensTotal,
                        )
                    }
                }
                markActivity(TurnActivity.Compacting)
            }
            "auto_compact_completed" -> {
                val before = update.long("tokensBefore") ?: update.long("tokens_before")
                val after = update.long("tokensAfter") ?: update.long("tokens_after")
                if (after != null) {
                    _state.update { it.copy(tokensUsed = after) }
                }
                if (!replaying) {
                    val msg = when {
                        before != null && after != null ->
                            "compacted ${formatTokens(before)} → ${formatTokens(after)}"
                        after != null -> "compacted to ${formatTokens(after)}"
                        else -> "compacted"
                    }
                    system(msg)
                    markActivity(TurnActivity.Thinking, force = true)
                    refreshContext()
                }
            }
            "auto_compact_failed" -> {
                if (!replaying) {
                    system("compact failed: ${update.str("error") ?: "unknown"}")
                    markActivity(TurnActivity.Thinking, force = true)
                }
            }
            "auto_compact_cancelled" -> {
                if (!replaying) {
                    system("compact cancelled")
                    markActivity(TurnActivity.Idle)
                }
            }
            "retry_state" -> applyRetryState(update)
            "current_mode_update",
            "session_info_update",
            -> { }
            else -> { }
        }
        update.obj("_meta")?.str("modelId")?.let { model ->
            _state.update { it.copy(model = model) }
        }
    }

    private fun harvestArtifact(sessionId: String, update: JsonObject) {
        val paths = imageAndFilePaths(update)
        if (paths.isEmpty()) return
        _state.update { st ->
            val extra = paths.map { path ->
                Artifact(
                    id = path,
                    sessionId = sessionId,
                    path = path,
                    mime = HostMedia.mime(path),
                    title = path.substringAfterLast('/'),
                    kind = ArtifactIndex.kindOf(path),
                )
            }
            st.copy(artifacts = (st.artifacts + extra).distinctBy { a -> a.path })
        }
    }

    private fun maybeFlushAssistant(sessionId: String) {
        val now = System.currentTimeMillis()
        if (now - lastFlush < 24 && pendingText.length < 80) return
        flushAssistant(sessionId)
    }

    private fun maybeFlushThought(sessionId: String) {
        val now = System.currentTimeMillis()
        if (now - lastFlush < 24 && pendingThought.length < 80) return
        flushThought(sessionId)
    }

    private fun flushBuffers() {
        val sid = _state.value.sessionId ?: return
        flushAssistant(sid)
        flushThought(sid)
    }

    private fun flushAssistant(sessionId: String) {
        if (pendingText.isEmpty()) return
        val chunk = pendingText.toString()
        pendingText.clear()
        lastFlush = System.currentTimeMillis()
        val id = assistantId ?: UUID.randomUUID().toString().also { assistantId = it }
        upsertText(id, sessionId, TranscriptKind.Assistant, chunk)
    }

    private fun flushThought(sessionId: String) {
        if (pendingThought.isEmpty()) return
        val chunk = pendingThought.toString()
        pendingThought.clear()
        lastFlush = System.currentTimeMillis()
        val id = thoughtId ?: UUID.randomUUID().toString().also { thoughtId = it }
        upsertText(id, sessionId, TranscriptKind.Thought, chunk)
    }

    private fun upsertText(id: String, sessionId: String, kind: TranscriptKind, chunk: String) {
        val items = currentItems()
        val idx = items.indexOfFirst { it.id == id }
        val next = if (idx >= 0) {
            val item = items[idx]
            val prev = (item.payload as? TranscriptPayload.Text)?.text.orEmpty()
            items.toMutableList().also {
                it[idx] = item.copy(payload = TranscriptPayload.Text(prev + chunk))
            }
        } else {
            items + TranscriptItem(
                id = id,
                sessionId = sessionId,
                kind = kind,
                createdAt = now(),
                payload = TranscriptPayload.Text(chunk),
            )
        }
        commitItems(next)
    }

    private fun system(msg: String) {
        val sid = _state.value.sessionId ?: "none"
        append(
            TranscriptItem(
                id = UUID.randomUUID().toString(),
                sessionId = sid,
                kind = TranscriptKind.System,
                createdAt = now(),
                payload = TranscriptPayload.Text(msg),
            ),
        )
    }

    private fun append(item: TranscriptItem) {
        commitItems(currentItems() + item)
    }

    private fun historyPage(): Boolean = replaying || itemSink != null

    private fun currentItems(): List<TranscriptItem> {
        itemSink?.let { return it.toList() }
        return if (replaying) synchronized(replayGate) { replayItems.toList() } else _state.value.items
    }

    private fun commitItems(next: List<TranscriptItem>) {
        val sink = itemSink
        if (sink != null) {
            sink.clear()
            sink.addAll(next)
            return
        }
        if (replaying) {
            synchronized(replayGate) {
                replayItems.clear()
                replayItems.addAll(next)
            }
        } else {
            _state.update { it.copy(items = next) }
        }
    }

    private fun startReplay() {
        replaying = true
        synchronized(replayGate) { replayItems.clear() }
        seenEventIds.clear()
        assistantId = null
        thoughtId = null
        pendingText.clear()
        pendingThought.clear()
    }

    private fun finishReplay(followFrom: Long? = null, historyStart: Long? = null) {
        if (!replaying) return
        flushBuffers()
        val snap = synchronized(replayGate) {
            val copy = replayItems.toList()
            replayItems.clear()
            copy
        }
        replaying = false
        val start = historyStart ?: 0L
        _state.value.sessionId?.let { sid ->
            cursorByAcp[sid] = JsonlCursor(start = start, after = followFrom ?: start)
        }
        _state.update {
            it.copy(
                items = snap,
                replaying = false,
                connecting = false,
                status = SessionStatus.Idle,
                historyStart = start,
                hasOlder = start > 0,
                loadingOlder = false,
            )
        }
        val sid = _state.value.sessionId
        if (sid != null) {
            system("attached $sid · latest page")
            startFollow(sid, followFrom)
        }
        refreshArtifacts()
        refreshPlan()
        flushQueue()
    }

    private fun refreshPlan() {
        val s = _state.value
        val id = s.sessionId ?: return
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return
        viewModelScope.launch {
            val snap = runCatching {
                bridge.sessionPlan(s.bridgeUrl, s.bridgeToken, id)
            }.getOrNull() ?: return@launch
            if (_state.value.sessionId != id) return@launch
            applyPlanSnapshot(snap)
        }
    }

    private fun applyPlanSnapshot(snap: PlanSnapshot) {
        _state.update {
            it.copy(
                planTodos = snap.todos.ifEmpty { it.planTodos },
                planMd = snap.planMd.ifBlank { it.planMd },
                planMode = snap.planMode.ifBlank { it.planMode },
            )
        }
    }

    private data class JsonlCursor(val start: Long, val after: Long)

    private suspend fun replayLatestPage(id: String): JsonlCursor? {
        val s = _state.value
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return null
        val batch = runCatching {
            bridge.tailUpdates(s.bridgeUrl, s.bridgeToken, id, tail = 400_000L)
        }.getOrNull() ?: return null
        withContext(Dispatchers.Default) {
            for (params in batch.events) {
                ingestJsonl(id, params)
            }
        }
        return JsonlCursor(start = batch.start, after = batch.after)
    }

    fun consumedScrollAnchor() = _state.update { it.copy(scrollAnchorId = null) }

    fun jumpToBriefing(itemId: String?) {
        _state.update {
            it.copy(
                tab = SessionTab.Transcript,
                scrollAnchorId = itemId ?: it.items.lastOrNull { row -> row.visibleInGrokback() }?.id,
            )
        }
    }

    fun loadOlder() {
        val st = _state.value
        if (st.loadingOlder || !st.hasOlder || st.sessionId == null) return
        val id = st.sessionId
        val start = st.historyStart
        viewModelScope.launch {
            _state.update { it.copy(loadingOlder = true) }
            try {
                val batch = bridge.tailUpdates(
                    st.bridgeUrl,
                    st.bridgeToken,
                    id,
                    before = start,
                )
                if (batch.events.isEmpty()) {
                    val newStart = recedeHistoryStart(start, batch.start, force = true)
                    _state.update {
                        it.copy(
                            historyStart = newStart,
                            hasOlder = newStart > 0L && newStart < start,
                            loadingOlder = false,
                        )
                    }
                    return@launch
                }
                val unique = run {
                    val sink = mutableListOf<TranscriptItem>()
                    val liveAssistant = assistantId
                    val liveThought = thoughtId
                    val liveText = pendingText.toString()
                    val liveThoughtText = pendingThought.toString()
                    assistantId = null
                    thoughtId = null
                    pendingText.clear()
                    pendingThought.clear()
                    itemSink = sink
                    try {
                        for (params in batch.events) {
                            ingestJsonl(id, params)
                        }
                        flushBuffers()
                    } finally {
                        itemSink = null
                        assistantId = liveAssistant
                        thoughtId = liveThought
                        pendingText.clear()
                        pendingText.append(liveText)
                        pendingThought.clear()
                        pendingThought.append(liveThoughtText)
                    }
                    val existingIds = _state.value.items.map { it.id }.toHashSet()
                    sink.filter { it.id !in existingIds }
                }
                val newStart = recedeHistoryStart(
                    start,
                    batch.start,
                    force = unique.isEmpty(),
                )
                _state.update {
                    it.copy(
                        items = unique + it.items,
                        historyStart = newStart,
                        hasOlder = newStart > 0L,
                        loadingOlder = false,
                    )
                }
            } catch (_: Exception) {
                itemSink = null
                _state.update { it.copy(loadingOlder = false) }
            }
        }
    }

    private fun recedeHistoryStart(current: Long, batchStart: Long, force: Boolean): Long {
        if (batchStart in 1 until current) return batchStart
        if (force || batchStart == current || batchStart >= current) {
            return if (current > JSONL_STEP) (current - JSONL_STEP).coerceAtLeast(0L) else 0L
        }
        return 0L
    }

    private fun ingestJsonl(id: String, params: JsonObject) {
        val sid = params["sessionId"]?.jsonPrimitive?.contentOrNull ?: id
        val update = params["update"] as? JsonObject ?: return
        applyUpdate(sid, update, eventId(params))
    }

    private fun startFollow(sessionId: String, from: Long? = null) {
        followJob?.cancel()
        val base = _state.value.bridgeUrl
        val token = _state.value.bridgeToken
        if (base.isBlank() || token.isBlank()) return
        followJob = viewModelScope.launch {
            var after = from ?: runCatching {
                bridge.tailUpdates(base, token, sessionId, -1L).after
            }.getOrDefault(-1L)
            while (
                _state.value.sessionId == sessionId &&
                _state.value.screen == Screen.Session
            ) {
                delay(800)
                val batch = runCatching {
                    bridge.tailUpdates(base, token, sessionId, after)
                }.getOrNull() ?: continue
                // Never rewind the follow cursor. An empty `{after:0}` from a
                // missing jsonl would otherwise replay the file from byte 0
                // and dump the oldest events onto the latest end of the list.
                if (batch.after > 0L && batch.after > after) after = batch.after
                for (params in batch.events) {
                    val sid = params["sessionId"]?.jsonPrimitive?.contentOrNull ?: sessionId
                    val update = params["update"] as? JsonObject ?: continue
                    applyUpdate(sid, update, eventId(params))
                }
            }
        }
    }

    private fun seenBefore(id: String): Boolean {
        if (id.isEmpty()) return false
        if (!seenEventIds.add(id)) return true
        while (seenEventIds.size > 4_000) {
            val first = seenEventIds.first()
            seenEventIds.remove(first)
        }
        return false
    }

    private fun eventId(obj: JsonObject): String? {
        val meta = obj["_meta"] as? JsonObject ?: return null
        return meta["eventId"]?.jsonPrimitive?.contentOrNull
    }

    private fun noteTokens(update: JsonObject) {
        if (replaying) return
        val meta = update["_meta"] as? JsonObject
        val used = meta?.long("totalTokens") ?: update.long("totalTokens")
        val out = meta?.long("outputTokens") ?: update.long("outputTokens")
        val window = meta?.positiveLong("contextWindow")
            ?: meta?.positiveLong("contextWindowTokens")
            ?: update.positiveLong("contextWindow")
        if (used == null && out == null && window == null) return
        _state.update {
            val nextUsed = used ?: it.tokensUsed
            val start = it.tokensAtTurnStart
            val delta = when {
                out != null -> out
                nextUsed != null && start != null -> (nextUsed - start).coerceAtLeast(0)
                else -> it.turnTokens
            }
            it.copy(
                tokensUsed = nextUsed,
                tokensTotal = window ?: it.tokensTotal,
                turnTokens = delta,
            )
        }
    }

    /**
     * Mid-turn activity, including follow-mode (a host turn we didn't send).
     * Compacting sticks until a compact terminal event; other activities
     * may replace Retrying once streaming resumes.
     */
    private fun markActivity(
        next: TurnActivity,
        tool: String? = null,
        attempt: Int? = null,
        max: Int? = null,
        force: Boolean = false,
    ) {
        if (replaying) return
        val t = now()
        _state.update { st ->
            if (!force &&
                st.activity == TurnActivity.Compacting &&
                next != TurnActivity.Idle &&
                next != TurnActivity.Compacting
            ) {
                return@update st
            }
            val leavingIdle = st.activity == TurnActivity.Idle && next != TurnActivity.Idle
            val phaseChanged = st.activity != next
            st.copy(
                activity = next,
                activityTool = when (next) {
                    TurnActivity.Tool -> tool
                    TurnActivity.Idle -> null
                    else -> st.activityTool
                },
                activityStartedAt = when {
                    next == TurnActivity.Idle -> null
                    leavingIdle || st.activityStartedAt == null -> t
                    else -> st.activityStartedAt
                },
                activityPhaseAt = when {
                    next == TurnActivity.Idle -> null
                    phaseChanged -> t
                    else -> st.activityPhaseAt
                },
                activityRetryAttempt = if (next == TurnActivity.Retrying) attempt else null,
                activityRetryMax = if (next == TurnActivity.Retrying) max else null,
                tokensAtTurnStart = if (leavingIdle) st.tokensUsed else st.tokensAtTurnStart,
                turnTokens = if (leavingIdle) 0L else st.turnTokens,
            )
        }
    }

    private fun applyRetryState(update: JsonObject) {
        val type = update.str("type")?.lowercase()
        val attempt = update.long("attempt")?.toInt()
        val max = update.long("maxRetries")?.toInt() ?: update.long("max_retries")?.toInt()
        val reason = update.str("reason") ?: update.str("message")
        when (type) {
            "exhausted", "failed" -> {
                markActivity(TurnActivity.Idle)
                val msg = reason ?: type
                if (!replaying) system("retry $type: $msg")
            }
            else -> {
                if (attempt != null || type == "retrying" || type == null) {
                    markActivity(TurnActivity.Retrying, attempt = attempt, max = max)
                }
            }
        }
    }

    private fun refreshContext() {
        val sid = _state.value.sessionId ?: return
        viewModelScope.launch {
            val raw = runCatching { client.sessionInfo(sid) }.getOrNull() ?: return@launch
            // JSON-RPC already unwraps once; Grok ext methods wrap again as
            // ExtMethodResult `{ result: SessionInfoResponse, error? }`.
            val info = raw.obj("result") ?: raw
            val ctx = info.obj("context") ?: info.obj("data")?.obj("context")
            val used = ctx?.positiveLong("used") ?: info.positiveLong("tokensUsed")
            val total = ctx?.positiveLong("total")
                ?: ctx?.positiveLong("contextWindow")
                ?: info.positiveLong("contextWindow")
            val thresh = ctx?.long("autoCompactThresholdPercent")?.toInt()
            val model = info.str("model") ?: info.str("modelDisplayName")
            val extra = (ctx?.get("usageCategories") as? JsonArray)?.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val label = o.str("label") ?: return@mapNotNull null
                val tokens = o.long("tokens")
                val detail = o.str("detail")
                val rhs = listOfNotNull(tokens?.let { formatTokens(it) }, detail).joinToString(" · ")
                label to rhs.ifBlank { return@mapNotNull null }
            }.orEmpty()
            _state.update {
                it.copy(
                    tokensUsed = used ?: it.tokensUsed,
                    tokensTotal = total ?: it.tokensTotal,
                    compactThreshold = thresh ?: it.compactThreshold,
                    model = model ?: it.model,
                    contextBreakdown = ContextBreakdown(
                        system = ctx?.long("systemPromptTokens"),
                        messages = ctx?.long("messageTokens"),
                        tools = ctx?.long("toolDefinitionsTokens"),
                        toolDefs = ctx?.long("toolDefinitionsCount"),
                        free = ctx?.long("freeTokens"),
                        turns = ctx?.long("turnCount") ?: info.long("turns"),
                        toolCalls = ctx?.long("toolCallCount"),
                        compactCount = ctx?.long("compactionCount"),
                        extra = extra,
                    ),
                )
            }
        }
    }

    private fun chunkText(update: JsonObject): String? {
        val c = update["content"] ?: return null
        return when (c) {
            is JsonObject -> c.str("text")
            is JsonPrimitive -> c.contentOrNull
            is JsonArray -> c.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("").ifBlank { null }
            else -> null
        }
    }

    override fun onCleared() {
        eventsJob?.cancel()
        reconnectJob?.cancel()
        followJob?.cancel()
        KeepAliveService.stop(appCtx)
        piper.stop()
        tts.shutdown()
        client.disconnect("cleared")
        super.onCleared()
    }

    companion object {
        private const val JSONL_STEP = 384L * 1024L
        private fun now() = System.currentTimeMillis()

        private fun isDuplicateUser(prev: String, text: String): Boolean {
            if (prev.isBlank() || text.isBlank()) return false
            if (prev == text) return true
            // Streaming user chunks, not prefixes like "" or "t".
            if (prev.length >= 12 && text.startsWith(prev)) return true
            if (text.length >= 12 && prev.startsWith(text)) return true
            return false
        }

        private fun isNoiseDisconnect(reason: String): Boolean {
            val r = reason.lowercase()
            return r.contains("eof") ||
                r.contains("socket") ||
                r.contains("broken pipe") ||
                r.contains("connection reset") ||
                r.contains("closed 1") ||
                r == "closed" ||
                r.contains("software caused connection abort")
        }

        private fun clientCommands() = listOf(
            SlashCommand("cancel", "client", "session/cancel"),
            SlashCommand("new", "client", "new session or switch project"),
            SlashCommand("parallel", "client", "work on this in parallel"),
            SlashCommand("project", "client", "switch project cwd"),
            SlashCommand("sessions", "client", "session list"),
            SlashCommand("archives", "client", "search past conversations"),
            SlashCommand("knowledge", "client", "browse host knowledge"),
            SlashCommand("topic", "client", "pin retrieval topic"),
            SlashCommand("life", "client", "switch home to ~/life"),
            SlashCommand("bot", "client", "create named bot"),
            SlashCommand("bots", "client", "bot roster"),
            SlashCommand("mcp", "client", "pin host MCP connector"),
            SlashCommand("loop", "client", "durable routine"),
            SlashCommand("compact", "client", "send /compact to agent"),
            SlashCommand("context", "client", "context window breakdown"),
        )

        private fun CachedSession.toRef() = SessionRef(
            id = id,
            hostId = "local",
            title = title,
            cwd = cwd,
            status = SessionStatus.Unknown,
            updatedAt = updatedAt,
            pendingPerm = false,
            model = model,
            kind = null,
        )

        private fun JsonObject.str(key: String): String? =
            this[key]?.jsonPrimitive?.contentOrNull

        private fun JsonObject.obj(key: String): JsonObject? =
            this[key] as? JsonObject

        private fun JsonObject.long(key: String): Long? {
            val p = this[key] as? JsonPrimitive ?: return null
            return p.longOrNull ?: p.content.toDoubleOrNull()?.toLong()
        }

        private fun JsonObject.positiveLong(key: String): Long? =
            long(key)?.takeIf { it > 0 }

        private fun summarizeTool(obj: JsonObject): String {
            val raw = obj["rawInput"] as? JsonObject
            if (raw != null) {
                val cmd = raw.str("command") ?: raw.str("cmd")
                val path = raw.str("path")
                    ?: raw.str("target_directory")
                    ?: raw.str("file_path")
                    ?: raw.str("target_file")
                val url = raw.str("url")
                return listOfNotNull(cmd, path, url).joinToString(" ").ifBlank {
                    raw.entries.take(3).joinToString(" ") { "${it.key}=${it.value}" }
                }
            }
            return obj.str("title").orEmpty()
        }

        private fun imageAndFilePaths(update: JsonObject): List<String> {
            val raw = update["rawInput"] as? JsonObject
            val candidates = listOfNotNull(
                raw?.str("path"),
                raw?.str("file_path"),
                raw?.str("target_file"),
                raw?.str("output"),
                raw?.str("url"),
                update.str("title"),
            )
            return candidates.filter { p ->
                val lower = p.lowercase()
                p.contains("/agent-artifacts/") &&
                    (HostMedia.isImage(p) ||
                        lower.endsWith(".html") ||
                        lower.endsWith(".htm"))
            }
        }

    }
}

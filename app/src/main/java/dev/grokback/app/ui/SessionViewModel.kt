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
import dev.grokback.app.data.Artifact
import dev.grokback.app.data.CachedSession
import dev.grokback.app.data.Filter
import dev.grokback.app.data.PendingPermission
import dev.grokback.app.data.PermissionChoice
import dev.grokback.app.data.SessionRef
import dev.grokback.app.data.SessionStatus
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
import kotlinx.serialization.json.JsonArray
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
    val composer: String = "",
    val fontSp: Int = 16,
    val sessions: List<SessionRef> = emptyList(),
    val sessionQuery: String = "",
    val filter: Filter = Filter.All,
    val creating: Boolean = false,
    val tab: SessionTab = SessionTab.Transcript,
    val artifacts: List<Artifact> = emptyList(),
    val preview: Artifact? = null,
    val planText: String = "",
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

enum class Screen { Pairing, Scan, Home, Settings, Session }

class SessionViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as GrokbackApp).pairingStore
    private val client = AcpClient()
    private val bridge = BridgeClient()
    private val appCtx = application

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
            installedVersionCode = AppUpdate.installedCode(application),
            installedVersionName = AppUpdate.installedName(application),
            sessions = store.loadCache().map { it.toRef() },
            commands = listOf(
                SlashCommand("cancel", "client", "session/cancel"),
                SlashCommand("new", "client", "back to list · session/new"),
                SlashCommand("sessions", "client", "session list"),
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

    init {
        eventsJob = viewModelScope.launch {
            client.events.collect { ev -> handleEvent(ev) }
        }
        if (store.hasHost()) {
            refreshSessions()
        }
    }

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
    fun openSettings() {
        _state.update { it.copy(screen = Screen.Settings, updateError = null) }
        checkAppUpdate()
    }
    fun closeSettings() = _state.update { it.copy(screen = Screen.Home) }

    fun checkAppUpdate() {
        val s = _state.value
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return
        viewModelScope.launch {
            val rel = runCatching { bridge.appLatest(s.bridgeUrl, s.bridgeToken) }.getOrNull()
            _state.update { it.copy(hostApp = rel) }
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
        if (v == "/") {
            _state.update { it.copy(composer = v, paletteOpen = true) }
        } else {
            _state.update { it.copy(composer = v) }
        }
    }
    fun onFont(delta: Int) = _state.update {
        it.copy(fontSp = (it.fontSp + delta).coerceIn(13, 22))
    }
    fun onQuery(v: String) = _state.update { it.copy(sessionQuery = v) }
    fun onFilter(f: Filter) = _state.update { it.copy(filter = f) }
    fun onTab(t: SessionTab) = _state.update { it.copy(tab = t) }
    fun closePalette() = _state.update { it.copy(paletteOpen = false) }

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
                refreshSessions()
                _state.update {
                    it.copy(connecting = false, screen = Screen.Home, error = null)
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
                    val ok = bridge.health(s.bridgeUrl)
                    _state.update { it.copy(bridgeOk = ok) }
                    if (ok) bridge.sessions(s.bridgeUrl, s.bridgeToken) else emptyList()
                }.getOrElse {
                    _state.update { st -> st.copy(bridgeOk = false) }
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
        viewModelScope.launch { attachNew(cwd) }
    }

    fun openSession(ref: SessionRef) {
        viewModelScope.launch { attachLoad(ref.id, ref.cwd, ref.title) }
    }

    private suspend fun attachNew(cwd: String) {
        _state.update { it.copy(connecting = true, error = null, items = emptyList(), pending = null) }
        try {
            ensureConnected()
            val created = client.newSession(cwd, yoloMode = _state.value.alwaysApprove)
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
            if (jsonlAt != null) {
                runCatching { client.resumeSession(id, cwdAbs) }
            } else {
                client.loadSession(id, cwdAbs)
            }
            finishReplay(followFrom = jsonlAt?.after, historyStart = jsonlAt?.start)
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
        store.lastSessionId = id
        store.cwd = cwd
        store.upsertCache(CachedSession(id, title.ifBlank { id.take(8) }, cwd, System.currentTimeMillis(), _state.value.model))
        KeepAliveService.start(appCtx, "session ${id.take(8)}")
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
                planText = "",
                items = if (replaying) emptyList() else it.items,
            )
        }
        if (!replaying) {
            system("attached $id · following host")
            refreshArtifacts()
            refreshContext()
            flushQueue()
            startFollow(id)
        }
    }

    fun backToList() {
        followJob?.cancel()
        KeepAliveService.stop(appCtx)
        _state.update {
            it.copy(screen = Screen.Home, sessionId = null, pending = null, preview = null)
        }
        refreshSessions()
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
        if (text.isEmpty() || s.status == SessionStatus.Running) return
        if (text.startsWith("/") && text.length > 1) {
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
        dispatchPrompt(sessionId, text)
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
        append(
            TranscriptItem(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                kind = TranscriptKind.User,
                createdAt = now(),
                payload = TranscriptPayload.Text(text),
            ),
        )
        _state.update {
            it.copy(
                composer = "",
                status = SessionStatus.Running,
                paletteOpen = false,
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
                client.prompt(sessionId, text)
            } catch (e: Exception) {
                val msg = e.message ?: "prompt failed"
                if (!isNoiseDisconnect(msg)) system(msg)
                _state.update { it.copy(status = SessionStatus.Idle) }
                markActivity(TurnActivity.Idle)
            }
        }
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
            "new" -> { backToList(); beginCreate(); true }
            "sessions" -> { backToList(); true }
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
        val id: JsonElement = try {
            kotlinx.serialization.json.Json.parseToJsonElement(pending.requestId)
        } catch (_: Exception) {
            JsonPrimitive(pending.requestId)
        }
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

    fun onVoiceFinal(text: String) {
        val pending = _state.value.pending
        if (pending != null) {
            when (text.trim().lowercase()) {
                "approve", "allow" -> {
                    val allow = pending.options.firstOrNull {
                        it.kind.contains("allow_once") || it.optionId == "allow-once"
                    }
                    if (allow != null) {
                        decidePermission(allow.optionId)
                        return
                    }
                }
                "deny", "no" -> {
                    val deny = pending.options.firstOrNull {
                        it.kind.contains("reject") || it.optionId.contains("reject")
                    }
                    decidePermission(deny?.optionId)
                    return
                }
                "cancel" -> {
                    cancelTurn()
                    return
                }
            }
        }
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
                if (got != null && got.first.contains("html")) {
                    val html = String(got.second, Charsets.UTF_8)
                    _state.update { it.copy(preview = a.copy(html = html), tab = SessionTab.Artifacts) }
                    return@launch
                }
                if (got != null) {
                    val b64 = Base64.encodeToString(got.second, Base64.NO_WRAP)
                    val html = "<img src=\"data:${got.first};base64,$b64\" />"
                    _state.update { it.copy(preview = a.copy(html = html, mime = "text/html"), tab = SessionTab.Artifacts) }
                    return@launch
                }
            }
            _state.update { it.copy(preview = a.copy(html = "<pre>needs bridge to fetch\n${a.path}</pre>")) }
        }
    }

    fun closePreview() = _state.update { it.copy(preview = null) }

    private fun refreshArtifacts() {
        viewModelScope.launch {
            val s = _state.value
            val sid = s.sessionId ?: return@launch
            if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return@launch
            val remote = runCatching { bridge.artifacts(s.bridgeUrl, s.bridgeToken, sid) }.getOrDefault(emptyList())
            val mapped = remote.mapNotNull { o ->
                val path = o["path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                Artifact(
                    id = path,
                    sessionId = sid,
                    path = path,
                    mime = o["mime"]?.jsonPrimitive?.contentOrNull ?: "text/html",
                    title = o["title"]?.jsonPrimitive?.contentOrNull ?: path.substringAfterLast('/'),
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
                KeepAliveService.start(appCtx, "Grok wants to run $name")
                markActivity(TurnActivity.WaitingPermission)
                _state.update {
                    it.copy(
                        status = SessionStatus.AwaitingPermission,
                        pending = PendingPermission(
                            requestId = ev.requestId.toString(),
                            toolName = name,
                            summary = summary,
                            rawJson = tool.toString(),
                            options = ev.options.map { o ->
                                PermissionChoice(o.optionId, o.name, o.kind)
                            },
                        ),
                    )
                }
            }
            is AcpEvent.PromptFinished -> {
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
            }
            is AcpEvent.Disconnected -> {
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
                    runCatching { client.resumeSession(sid, s.cwd) }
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
                val entries = update["entries"] as? JsonArray
                val text = entries?.joinToString("\n") { el ->
                    val o = el as? JsonObject ?: return@joinToString el.toString()
                    val st = o.str("status") ?: ""
                    val content = o.str("content") ?: o.str("title") ?: ""
                    "- [$st] $content"
                } ?: update.toString()
                _state.update { it.copy(planText = text) }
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
        flushBuffers()
        val snap = synchronized(replayGate) {
            val copy = replayItems.toList()
            replayItems.clear()
            copy
        }
        replaying = false
        val start = historyStart ?: 0L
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
        flushQueue()
    }

    private data class JsonlCursor(val start: Long, val after: Long)

    private suspend fun replayLatestPage(id: String): JsonlCursor? {
        val s = _state.value
        if (s.bridgeUrl.isBlank() || s.bridgeToken.isBlank()) return null
        val batch = runCatching {
            bridge.tailUpdates(s.bridgeUrl, s.bridgeToken, id, tail = 400_000L)
        }.getOrNull() ?: return null
        for (params in batch.events) {
            ingestJsonl(id, params)
        }
        return JsonlCursor(start = batch.start, after = batch.after)
    }

    fun consumedScrollAnchor() = _state.update { it.copy(scrollAnchorId = null) }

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
            SlashCommand("new", "client", "back to list · session/new"),
            SlashCommand("sessions", "client", "session list"),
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

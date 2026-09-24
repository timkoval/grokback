package dev.grokback.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import dev.grokback.app.data.Artifact
import dev.grokback.app.data.ArtifactIndex
import dev.grokback.app.data.PermissionChoice
import dev.grokback.app.data.SessionTab
import dev.grokback.app.data.SlashCommand
import dev.grokback.app.data.SessionStatus
import dev.grokback.app.data.ToolStatus
import dev.grokback.app.data.TranscriptItem
import dev.grokback.app.data.TranscriptKind
import dev.grokback.app.data.TranscriptPayload

@OptIn(FlowPreview::class)
@Composable
fun SessionScreen(
    state: UiState,
    onComposer: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onDecide: (String?) -> Unit,
    onToggleTool: (String) -> Unit,
    onTogglePerm: () -> Unit,
    onBack: () -> Unit,
    onFont: (Int) -> Unit,
    onTab: (SessionTab) -> Unit,
    onArtifact: (Artifact) -> Unit,
    onClosePreview: () -> Unit,
    onSlash: (SlashCommand) -> Unit,
    onClosePalette: () -> Unit,
    onVoice: (String, Boolean) -> Unit,
    onLoadOlder: () -> Unit = {},
    onConsumedScroll: () -> Unit = {},
    onOpenContext: () -> Unit = {},
    onCloseContext: () -> Unit = {},
    onFocusWorkstream: (String) -> Unit = {},
    onParallel: () -> Unit = {},
    onBot: () -> Unit = {},
    onRoster: () -> Unit = {},
    onSettings: () -> Unit = {},
    onAttach: (android.net.Uri) -> Unit = {},
    onDropAttach: (String) -> Unit = {},
    onPinMcp: (String) -> Unit = {},
    onDropMcp: (String) -> Unit = {},
    onOpenMcp: () -> Unit = {},
    onKnowledge: () -> Unit = {},
    onJumpBriefing: (String?) -> Unit = {},
    onListenConsumed: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var canLoadOlder by remember { mutableStateOf(false) }
    var followLatest by remember { mutableStateOf(true) }
    canLoadOlder = state.hasOlder && !state.loadingOlder
    val rows = remember(state.items) {
        state.items.filter { it.visibleInGrokback() }.asReversed()
    }
    val followSig = remember(rows, state.activity) {
        val head = rows.firstOrNull()
        val len = (head?.payload as? TranscriptPayload.Text)?.text?.length ?: 0
        "${head?.id}:$len:${state.activity}"
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .collect { (dragging, idx) ->
                if (dragging && idx > 0) followLatest = false
                else if (idx == 0) followLatest = true
            }
    }
    LaunchedEffect(state.autoScroll) {
        if (state.autoScroll) {
            followLatest = true
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(followSig, state.autoScroll, followLatest, state.loadingOlder, state.replaying) {
        if (state.autoScroll && followLatest && !state.loadingOlder && !state.replaying) {
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(state.scrollAnchorId, rows) {
        val id = state.scrollAnchorId ?: return@LaunchedEffect
        val i = rows.indexOfFirst { it.id == id }
        if (i >= 0) {
            followLatest = i == 0
            listState.scrollToItem(i)
        }
        onConsumedScroll()
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()?.index ?: 0
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            Triple(first to last, info.totalItemsCount, canLoadOlder)
        }
            .debounce(400)
            .collect { (range, n, canLoad) ->
                val (first, last) = range
                // reverseLayout: 0 = newest at the bottom. Page only after
                // scrolling up so we don't ingest the whole file on open.
                if (first > 0 && last >= n - 2 && canLoad) {
                    onLoadOlder()
                }
            }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg),
    ) {
        val briefing = briefingOf(
            status = state.status,
            activity = state.activity,
            activityTool = state.activityTool,
            pendingTool = state.pending?.toolName,
            pendingSummary = state.pending?.summary,
            items = state.items,
            compactHint = state.compactHint,
            nextRoutineHint = state.nextRoutineHint,
            topic = state.topicLine,
        )
        StatusBar(state, briefing.verb, onBack, onFont, onSlash, onOpenContext, onSettings)
        if (state.updateReady) {
            Text(
                "update  ${state.hostApp?.versionName}  ·  settings",
                color = Green,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        BriefingStrip(briefing, onJump = onJumpBriefing)
        if (state.homeMode == "workstreams") {
            WorkstreamChipRow(
                streams = state.workstreams.ifEmpty {
                    listOfNotNull(
                        state.focusedWorkstreamId?.let { id ->
                            dev.grokback.app.data.WorkstreamRef(
                                id = id,
                                name = id,
                                kind = dev.grokback.app.data.WorkstreamKind.Home,
                                cwd = state.cwd,
                                acpSessionId = state.sessionId,
                                status = state.status,
                                topicLabel = null,
                                pendingPerm = state.pending != null,
                                pendingSummary = null,
                                model = state.model,
                                parentId = null,
                            )
                        },
                    )
                },
                focusedId = state.focusedWorkstreamId,
                onFocus = onFocusWorkstream,
                onParallel = onParallel,
                onBot = onBot,
                onRoster = onRoster,
            )
        }
        TabBar(state.tab, onTab)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (state.tab) {
                SessionTab.Transcript -> Column(Modifier.fillMaxSize()) {
                    if (state.hasOlder) {
                        Text(
                            if (state.loadingOlder) "loading older…" else "↑  older messages",
                            color = if (state.loadingOlder) FgDim else Green,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BgRaised)
                                .clickable(enabled = !state.loadingOlder, onClick = onLoadOlder)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        userScrollEnabled = true,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 16.dp,
                            vertical = 12.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
                    ) {
                        items(
                            items = rows,
                            key = { "${it.kind}-${it.id}-${it.createdAt}" },
                            contentType = { it.kind },
                        ) { item ->
                            TranscriptRow(
                                item,
                                state.fontSp,
                                state.bridgeUrl,
                                state.bridgeToken,
                                onToggleTool,
                            )
                        }
                    }
                }
                SessionTab.Artifacts -> ArtifactPane(state, onArtifact, onClosePreview)
                SessionTab.Plan -> Text(
                    state.planText.ifBlank { "# no plan update yet" },
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = state.fontSp.sp,
                    modifier = Modifier.padding(12.dp),
                )
                SessionTab.Info -> Text(
                    "id ${state.sessionId}\ncwd ${state.cwd}\nmodel ${state.model}\nmode ${state.status}\nask-default  yolo=${state.alwaysApprove}\nreconnecting=${state.reconnecting}",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = state.fontSp.sp,
                    modifier = Modifier.padding(12.dp),
                )
            }
            if (state.paletteOpen) {
                Palette(state.commands, onSlash, onClosePalette)
            }
            if (state.mcpPaletteOpen) {
                McpPalette(
                    servers = state.mcpServers,
                    filter = state.composer.substringAfterLast('@', ""),
                    onPin = onPinMcp,
                    onClose = onClosePalette,
                )
            }
            if (state.tab == SessionTab.Transcript && state.autoScroll && !followLatest) {
                Text(
                    "↓  latest",
                    color = Green,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                        .background(BgRaised)
                        .border(1.dp, Green)
                        .clickable {
                            followLatest = true
                            scope.launch { listState.scrollToItem(0) }
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        TurnStatusRow(
            activity = state.activity,
            toolTitle = state.activityTool,
            startedAt = state.activityStartedAt,
            phaseAt = state.activityPhaseAt,
            retryAttempt = state.activityRetryAttempt,
            retryMax = state.activityRetryMax,
            turnTokens = state.turnTokens,
            onCancel = onCancel,
        )
        if (state.contextSheetOpen) {
            ContextBreakdownSheet(
                used = state.tokensUsed,
                total = state.tokensTotal,
                model = state.model,
                compactAt = state.compactThreshold,
                compactHint = state.compactHint,
                breakdown = state.contextBreakdown,
                onDismiss = onCloseContext,
                onCompact = {
                    onCloseContext()
                    onSlash(SlashCommand("compact", "client", "send /compact to agent"))
                },
            )
        }
        state.pending?.let { perm ->
            PermissionBar(perm.toolName, perm.summary, perm.rawJson, perm.options, perm.expanded, onDecide, onTogglePerm)
        }
        Composer(
            value = state.composer,
            running = state.status == SessionStatus.Running,
            awaiting = state.status == SessionStatus.AwaitingPermission,
            attachments = state.attachments,
            onChange = onComposer,
            onSend = onSend,
            onCancel = onCancel,
            onVoice = onVoice,
            listenArmed = state.listenArmed,
            onListenConsumed = onListenConsumed,
            onAttach = onAttach,
            onDropAttach = onDropAttach,
            pinnedMcp = state.pinnedMcp,
            onDropMcp = onDropMcp,
            onOpenMcp = onOpenMcp,
        )
    }
}

@Composable
private fun StatusBar(
    state: UiState,
    verb: String,
    onDisconnect: () -> Unit,
    onFont: (Int) -> Unit,
    onSlash: (SlashCommand) -> Unit,
    onOpenContext: () -> Unit,
    onSettings: () -> Unit = {},
) {
    val spin = when {
        state.replaying -> "…"
        state.status == SessionStatus.Running -> "⠋"
        state.status == SessionStatus.AwaitingPermission -> "!"
        state.status == SessionStatus.Idle -> "●"
        else -> "○"
    }
    val color = when {
        state.replaying -> Amber
        state.status == SessionStatus.Running -> Green
        state.status == SessionStatus.AwaitingPermission -> Amber
        state.status == SessionStatus.Idle -> Green
        else -> FgDim
    }
    val cwdBase = state.cwd.trimEnd('/').substringAfterLast('/')
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChromeBg)
            .border(1.dp, Line)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val ctx = state.contextPct?.let { "${it.toInt()}%" } ?: ""
        Text(
            "$spin  ${state.hostName}  $cwdBase  $verb  $ctx",
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        ContextChip(
            used = state.tokensUsed,
            total = state.tokensTotal,
            compactHint = state.compactHint,
            onClick = onOpenContext,
            onCompact = { onSlash(SlashCommand("compact", "client", "send /compact to agent")) },
        )
        TextButton(onClick = { onFont(-1) }) { Text("-", color = FgDim, fontFamily = FontFamily.Monospace) }
        TextButton(onClick = { onFont(1) }) { Text("+", color = FgDim, fontFamily = FontFamily.Monospace) }
        TextButton(onClick = onSettings) { Text("set", color = FgDim, fontFamily = FontFamily.Monospace) }
        TextButton(onClick = onDisconnect) { Text("list", color = FgDim, fontFamily = FontFamily.Monospace) }
    }
}

@Composable
private fun TranscriptRow(
    item: TranscriptItem,
    fontSp: Int,
    bridgeUrl: String,
    bridgeToken: String,
    onToggleTool: (String) -> Unit,
) {
    when {
        item.kind == TranscriptKind.User -> {
            val text = (item.payload as? TranscriptPayload.Text)?.text.orEmpty()
            UserPromptCard(text, fontSp)
        }
        item.kind == TranscriptKind.Assistant -> {
            val text = (item.payload as? TranscriptPayload.Text)?.text.orEmpty()
            MarkdownBody(
                source = text,
                fontSp = fontSp,
                color = Fg,
                bridgeUrl = bridgeUrl,
                bridgeToken = bridgeToken,
            )
        }
        else -> SpeakerFrame(item.kind) {
    when (val p = item.payload) {
        is TranscriptPayload.Text -> {
            val prefix = when (item.kind) {
                TranscriptKind.Thought -> "· "
                TranscriptKind.System -> "# "
                else -> ""
            }
            val color = when (item.kind) {
                TranscriptKind.Thought -> FgDim
                TranscriptKind.System -> Amber
                else -> Fg
            }
            if (item.kind == TranscriptKind.Thought) {
                Text(
                    "· think  ${p.text.take(80)}${if (p.text.length > 80) "…" else ""}",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = (fontSp - 2).sp,
                )
            } else if (item.kind == TranscriptKind.Assistant) {
                MarkdownBody(
                    source = p.text,
                    fontSp = fontSp,
                    color = color,
                    bridgeUrl = bridgeUrl,
                    bridgeToken = bridgeToken,
                )
            } else {
                Text(
                    prefix + p.text,
                    color = color,
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSp.sp,
                    lineHeight = (fontSp * 1.4f).sp,
                )
            }
        }
        is TranscriptPayload.Tool -> {
            val mark = when (p.status) {
                ToolStatus.Pending, ToolStatus.Running -> "…"
                ToolStatus.Failed -> "✗"
                else -> "✓"
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleTool(item.id) }
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "$mark  ${p.title}  ${p.rawInputSummary}".trim(),
                    color = Amber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = (fontSp - 2).sp,
                )
                p.imageSrcs.forEach { src ->
                    HostImage(src, p.title, bridgeUrl, bridgeToken)
                }
                if (p.expanded && p.output.isNotBlank()) {
                    Text(
                        p.output,
                        color = FgDim,
                        fontFamily = FontFamily.Monospace,
                        fontSize = (fontSp - 2).sp,
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .padding(start = 8.dp),
                    )
                }
            }
        }
        is TranscriptPayload.Permission -> { }
    }
        }
    }
}

@Composable
private fun UserPromptCard(text: String, fontSp: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PromptBg)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "❯",
            color = PromptAccent,
            fontFamily = FontFamily.Monospace,
            fontSize = fontSp.sp,
            lineHeight = (fontSp * 1.4f).sp,
        )
        Text(
            text,
            color = Fg,
            fontFamily = FontFamily.Monospace,
            fontSize = fontSp.sp,
            lineHeight = (fontSp * 1.4f).sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SpeakerFrame(
    kind: TranscriptKind,
    content: @Composable () -> Unit,
) {
    val bar = when (kind) {
        TranscriptKind.User -> Green
        TranscriptKind.Assistant -> GrokAccent
        TranscriptKind.System -> Amber
        TranscriptKind.Tool -> Amber
        TranscriptKind.Thought -> FgDim
        TranscriptKind.Permission -> Amber
    }
    val bg = when (kind) {
        TranscriptKind.User -> YouBg
        TranscriptKind.Assistant -> GrokBg
        TranscriptKind.Thought -> Color.Transparent
        else -> BgRaised
    }
    val label = when (kind) {
        TranscriptKind.User -> "you"
        TranscriptKind.Assistant -> "grok"
        TranscriptKind.System -> "sys"
        TranscriptKind.Tool -> "tool"
        TranscriptKind.Thought -> "think"
        TranscriptKind.Permission -> "perm"
    }
    val rail = 3.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .drawBehind {
                drawRect(
                    color = bar,
                    topLeft = Offset.Zero,
                    size = Size(rail.toPx(), size.height),
                )
            }
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            label,
            color = bar,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
        )
        content()
    }
}

@Composable
private fun PermissionBar(
    toolName: String,
    summary: String,
    rawJson: String,
    options: List<PermissionChoice>,
    expanded: Boolean,
    onDecide: (String?) -> Unit,
    onToggle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgRaised)
            .border(1.dp, Amber)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("permission  $toolName", color = Amber, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        Text(summary, color = Fg, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        Text(
            if (expanded) rawJson else "tap to expand raw",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            modifier = Modifier
                .heightIn(max = 160.dp)
                .clickable(onClick = onToggle),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val allow = options.firstOrNull { it.kind.contains("allow_once", true) || it.optionId == "allow-once" }
            val always = options.firstOrNull {
                it.kind.contains("allow_always", true) ||
                    it.optionId.contains("always") ||
                    it.optionId.contains("session")
            }
            val deny = options.firstOrNull { it.kind.contains("reject", true) || it.optionId.contains("reject") }
            PermBtn("Allow once", Green, allow?.optionId, onDecide)
            if (always != null) PermBtn("Always this session", Amber, always.optionId, onDecide)
            PermBtn("Deny", Red, deny?.optionId ?: options.firstOrNull { it.kind.contains("reject", true) }?.optionId, onDecide)
        }
    }
}

@Composable
private fun PermBtn(label: String, color: androidx.compose.ui.graphics.Color, optionId: String?, onDecide: (String?) -> Unit) {
    Button(
        onClick = { onDecide(optionId) },
        enabled = optionId != null || label == "Deny",
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Bg),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(label, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}

@Composable
private fun Composer(
    value: String,
    running: Boolean,
    awaiting: Boolean,
    attachments: List<dev.grokback.app.data.PromptAttachment> = emptyList(),
    onChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onVoice: (String, Boolean) -> Unit,
    listenArmed: Boolean = false,
    onListenConsumed: () -> Unit = {},
    onAttach: (android.net.Uri) -> Unit = {},
    onDropAttach: (String) -> Unit = {},
    pinnedMcp: List<String> = emptyList(),
    onDropMcp: (String) -> Unit = {},
    onOpenMcp: () -> Unit = {},
) {
    val context = LocalContext.current
    var listening by remember { mutableStateOf(false) }
    var micHint by remember { mutableStateOf<String?>(null) }
    val recognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }
    fun startListen() {
        val r = recognizer
        if (r == null) {
            micHint = "no speech recognizer"
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            r.startListening(intent)
            listening = true
            micHint = null
        } catch (_: Exception) {
            listening = false
            micHint = "mic failed"
        }
    }
    val micPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startListen() else {
            listening = false
            micHint = "mic permission denied"
        }
    }
    DisposableEffect(recognizer) {
        onDispose { recognizer?.destroy() }
    }
    DisposableEffect(recognizer, onVoice) {
        recognizer?.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { listening = false }
                override fun onError(error: Int) {
                    listening = false
                    micHint = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "mic permission denied"
                        SpeechRecognizer.ERROR_NO_MATCH -> null
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "speech network"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "mic busy"
                        else -> "mic error $error"
                    }
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (text.isNotBlank()) {
                        micHint = null
                        onVoice(text, true)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!text.isNullOrBlank()) onVoice(text, false)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            },
        )
        onDispose { }
    }
    LaunchedEffect(listenArmed, running) {
        if (listenArmed && !running && !listening) {
            startListen()
            onListenConsumed()
        }
    }

    val pickFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris -> uris.forEach(onAttach) }
    Column(modifier = Modifier.fillMaxWidth().background(BgRaised).border(1.dp, Line)) {
        if (attachments.isNotEmpty() || pinnedMcp.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pinnedMcp.forEach { name ->
                    Text(
                        "× @$name",
                        color = Green,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clickable { onDropMcp(name) }
                            .padding(4.dp),
                    )
                }
                attachments.forEach { a ->
                    Text(
                        "× ${a.name}",
                        color = Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clickable { onDropAttach(a.id) }
                            .padding(4.dp),
                    )
                }
            }
        }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .background(Bg)
                .padding(8.dp),
        ) {
            if (value.isEmpty()) {
                Text(
                    micHint ?: "❯  type  ·  /  ·  @  ·  att  ·  mic",
                    color = if (micHint != null) Amber else FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                textStyle = TextStyle(color = Fg, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                cursorBrush = SolidColor(Green),
                modifier = Modifier.fillMaxWidth(),
                maxLines = 6,
            )
        }
        TextButton(
            onClick = onOpenMcp,
            enabled = !running,
        ) {
            Text("@", color = if (pinnedMcp.isNotEmpty()) Green else FgDim, fontFamily = FontFamily.Monospace)
        }
        TextButton(
            onClick = { pickFiles.launch("*/*") },
            enabled = !running,
        ) {
            Text("att", color = if (attachments.isNotEmpty()) Green else FgDim, fontFamily = FontFamily.Monospace)
        }
        TextButton(
            onClick = {
                if (listening) {
                    recognizer?.stopListening()
                    listening = false
                    return@TextButton
                }
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    micPerm.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    startListen()
                }
            },
        ) {
            Text(if (listening) "rec" else "mic", color = if (listening) Amber else FgDim, fontFamily = FontFamily.Monospace)
        }
        if (running) {
            TextButton(onClick = onCancel) {
                Text("stop", color = Red, fontFamily = FontFamily.Monospace)
            }
        } else {
            TextButton(onClick = onSend, enabled = value.isNotBlank() || attachments.isNotEmpty()) {
                Text("send", color = Green, fontFamily = FontFamily.Monospace)
            }
        }
    }
    }
}

@Composable
private fun TabBar(tab: SessionTab, onTab: (SessionTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgRaised)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SessionTab.entries.forEach { t ->
            TextButton(onClick = { onTab(t) }) {
                Text(
                    t.name.lowercase(),
                    color = if (tab == t) Green else FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun ArtifactPane(
    state: UiState,
    onArtifact: (Artifact) -> Unit,
    onClosePreview: () -> Unit,
) {
    val preview = state.preview
    if (preview != null && HostMedia.isRaster(preview.path)) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            TextButton(onClick = onClosePreview) {
                Text("← ${preview.title}", color = Green, fontFamily = FontFamily.Monospace)
            }
            HostImage(preview.path, preview.title, state.bridgeUrl, state.bridgeToken)
        }
        return
    }
    if (preview?.html != null) {
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = onClosePreview) {
                Text("← ${preview.title}", color = Green, fontFamily = FontFamily.Monospace)
            }
            ArtifactWebView(preview.html)
        }
        return
    }
    val grouped = remember(state.artifacts) { groupArtifacts(state.artifacts) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (state.artifacts.isEmpty()) {
            item {
                Text(
                    "no artifacts yet · drop files in ~/agent-artifacts/local/artifacts/{kicad,plots,docs,builds}/",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
        }
        grouped.forEach { (kind, files) ->
            val open = kind !in collapsed
            item(key = "kind-$kind") {
                Text(
                    "${if (open) "▾" else "▸"}  $kind/  ${files.size}",
                    color = if (open) Green else FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BgRaised)
                        .border(1.dp, Line)
                        .clickable {
                            collapsed = if (open) collapsed + kind else collapsed - kind
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            if (open) {
                items(files, key = { it.path }) { a ->
                    Text(
                        a.title + "\n  " + a.relative.ifBlank { a.path },
                        color = Fg,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Line)
                            .clickable { onArtifact(a) }
                            .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }
}

private fun groupArtifacts(artifacts: List<Artifact>): List<Pair<String, List<Artifact>>> =
    ArtifactIndex.group(artifacts)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ArtifactWebView(html: String) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                webViewClient = WebViewClient()
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                loadDataWithBaseURL(
                    "https://artifact.grokback.local/",
                    html,
                    "text/html",
                    "utf-8",
                    null,
                )
            }
        },
        update = { view ->
            view.loadDataWithBaseURL(
                "https://artifact.grokback.local/",
                html,
                "text/html",
                "utf-8",
                null,
            )
        },
    )
}

@Composable
private fun Palette(
    commands: List<SlashCommand>,
    onSlash: (SlashCommand) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgRaised)
            .border(1.dp, Green)
            .padding(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("palette", color = Green, fontFamily = FontFamily.Monospace)
            TextButton(onClick = onClose) { Text("esc", color = FgDim, fontFamily = FontFamily.Monospace) }
        }
        commands.forEach { c ->
            Text(
                "/${c.name}  (${c.source})  ${c.description}",
                color = Fg,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSlash(c) }
                    .padding(vertical = 6.dp),
            )
        }
        if (commands.isEmpty()) {
            Text("no advertised commands yet", color = FgDim, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}

@Composable
private fun McpPalette(
    servers: List<dev.grokback.app.data.McpRef>,
    filter: String,
    onPin: (String) -> Unit,
    onClose: () -> Unit,
) {
    val q = filter.trim().lowercase()
    val rows = servers.filter { q.isEmpty() || it.name.lowercase().startsWith(q) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgRaised)
            .border(1.dp, Green)
            .padding(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("mcp", color = Green, fontFamily = FontFamily.Monospace)
            TextButton(onClick = onClose) { Text("esc", color = FgDim, fontFamily = FontFamily.Monospace) }
        }
        rows.forEach { m ->
            val mark = if (m.enabled) "●" else "○"
            Text(
                "$mark  @${m.name}" + if (m.enabled) "" else "  (disabled on host)",
                color = if (m.enabled) Fg else FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPin(m.name) }
                    .padding(vertical = 6.dp),
            )
        }
        if (rows.isEmpty()) {
            Text(
                "no MCP servers in ~/.grok/config.toml",
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
    }
}

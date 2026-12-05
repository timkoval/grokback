package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.grokback.app.data.SessionStatus
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce

@OptIn(FlowPreview::class)

/** FlexWindow / square-cover session: voice first, last lines, chips. Same ViewModel. */
@Composable
fun CoverSession(
    state: UiState,
    onComposer: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onDecide: (String?) -> Unit,
    onTogglePerm: () -> Unit,
    onFocusWorkstream: (String) -> Unit,
    onParallel: () -> Unit,
    onBot: () -> Unit,
    onRoster: () -> Unit,
    onSettings: () -> Unit,
    onInstallUpdate: (android.content.Context) -> Unit,
    onVoice: (String, Boolean) -> Unit,
    onListenConsumed: () -> Unit,
    onHostAudio: (ByteArray) -> Unit,
    onDecidePlan: (String) -> Unit,
    onAnswerQuestion: (String) -> Unit,
    onCancelQuestion: () -> Unit,
    onLoadOlder: () -> Unit = {},
    onToggleTool: (String) -> Unit = {},
    onSpeakItem: (String, String) -> Unit = { _, _ -> },
) {
    val listState = rememberLazyListState()
    val rows = remember(state.items) {
        state.items.filter { it.visibleInGrokback() }.asReversed()
    }
    var followLatest by remember { mutableStateOf(true) }
    val canLoadOlder = state.hasOlder && !state.loadingOlder
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { idx -> followLatest = idx == 0 }
    }
    LaunchedEffect(rows.firstOrNull()?.id, followLatest) {
        if (followLatest) listState.scrollToItem(0)
    }
    LaunchedEffect(listState, canLoadOlder, rows.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            Triple(last, info.totalItemsCount, canLoadOlder)
        }
            .debounce(400)
            .collect { (last, n, canLoad) ->
                if (canLoad && n > 0 && last >= n - 2) onLoadOlder()
            }
    }
    val cwd = state.cwd.trimEnd('/').substringAfterLast('/').ifBlank { "—" }
    val spin = when {
        state.status == SessionStatus.Running -> "⠋"
        state.status == SessionStatus.AwaitingPermission -> "!"
        state.status == SessionStatus.Idle -> "●"
        else -> "○"
    }
    val verb = when (state.status) {
        SessionStatus.Running -> state.activity.name.lowercase().take(8).ifBlank { "run" }
        SessionStatus.AwaitingPermission -> "auth"
        SessionStatus.Idle -> "idle"
        else -> "—"
    }
    CompactChrome(minInteractive = Dp.Unspecified) {
        Column(Modifier.fillMaxSize().background(Bg)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChromeBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "$spin  ${state.hostName}  $cwd  $verb",
                    color = Green,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (state.updateReady) {
                    val ctx = LocalContext.current
                    ChromeTap("upd", Amber, onClick = { onInstallUpdate(ctx) })
                }
                ChromeTap("set", FgDim, onClick = onSettings)
            }
            if (state.homeMode == "workstreams") {
                WorkstreamChipRow(
                    streams = state.workstreams,
                    focusedId = state.focusedWorkstreamId,
                    onFocus = onFocusWorkstream,
                    onParallel = onParallel,
                    onBot = onBot,
                    onRoster = onRoster,
                    compact = true,
                    showBots = false,
                )
            }
            Box(
                Modifier
                    .weight(1f, fill = true)
                    .fillMaxWidth()
                    .heightIn(min = 72.dp),
            ) {
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
                ) {
                    items(
                        rows,
                        key = { "${it.kind}-${it.id}-${it.createdAt}" },
                    ) { item ->
                        TranscriptRow(
                            item,
                            fontSp = (state.fontSp - 2).coerceIn(12, 16),
                            bridgeUrl = state.bridgeUrl,
                            bridgeToken = state.bridgeToken,
                            onToggleTool = onToggleTool,
                            speaking = state.speakingItemId == item.id,
                            onSpeak = onSpeakItem,
                        )
                    }
                    if (state.hasOlder) {
                        item(key = "older") {
                            Text(
                                if (state.loadingOlder) "loading…" else "↑  older",
                                color = if (state.loadingOlder) FgDim else Green,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = canLoadOlder, onClick = onLoadOlder)
                                    .padding(vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            state.pendingPlan?.let { plan ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(BgRaised)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("plan", color = Amber, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    ChromeTap("y", Green, onClick = { onDecidePlan("approved") })
                    ChromeTap("c", Amber, onClick = { onDecidePlan("changes") })
                    ChromeTap("A", Red, onClick = { onDecidePlan("abandoned") })
                }
            }
            state.pendingQuestion?.let { q ->
                val cur = q.current
                Column(Modifier.fillMaxWidth().background(BgRaised).padding(8.dp)) {
                    Text(cur?.question ?: "question", color = Green, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        cur?.options.orEmpty().take(4).forEach { opt ->
                            ChromeTap(opt.label.take(12), Green, onClick = { onAnswerQuestion(opt.label) })
                        }
                        ChromeTap("n", Red, onClick = onCancelQuestion)
                    }
                }
            }
            state.pending?.let { perm ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(BgRaised)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        perm.toolName,
                        color = Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable(onClick = onTogglePerm),
                    )
                    val allow = perm.options.firstOrNull { it.kind.contains("allow_once", true) || it.optionId == "allow-once" }
                    val deny = perm.options.firstOrNull { it.kind.contains("reject", true) || it.optionId.contains("reject") }
                    ChromeTap("y", Green, onClick = { onDecide(allow?.optionId) })
                    ChromeTap("n", Red, onClick = { onDecide(deny?.optionId) })
                }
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
                onHostAudio = onHostAudio,
                hostStt = state.hostStt && state.whisperAvailable,
                transcribing = state.transcribing,
                pinnedMcp = emptyList(),
                compact = true,
            )
        }
    }
}

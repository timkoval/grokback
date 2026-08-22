package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class TurnActivity {
    Idle,
    Thinking,
    Responding,
    Tool,
    WaitingPermission,
    Compacting,
    Retrying,
}

data class ContextBreakdown(
    val system: Long? = null,
    val messages: Long? = null,
    val tools: Long? = null,
    val toolDefs: Long? = null,
    val free: Long? = null,
    val turns: Long? = null,
    val toolCalls: Long? = null,
    val compactCount: Long? = null,
    val extra: List<Pair<String, String>> = emptyList(),
)

fun formatTokens(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 10_000 -> String.format("%.1fK", n / 1_000.0)
    n < 1_000_000 -> "${n / 1_000}K"
    n < 10_000_000 -> String.format("%.1fM", n / 1_000_000.0)
    else -> "${n / 1_000_000}M"
}

/** Pager `format_duration`: `0.5s` / `5.2s` / `10s` / `1m20s` / `1h2m3s`. */
fun formatElapsed(ms: Long): String {
    val clamped = ms.coerceAtLeast(0)
    return when {
        clamped < 10_000L -> String.format("%.1fs", clamped / 1000.0)
        clamped < 60_000L -> "${clamped / 1000}s"
        clamped < 3_600_000L -> {
            val s = clamped / 1000
            "${s / 60}m${s % 60}s"
        }
        else -> {
            val s = clamped / 1000
            val h = s / 3600
            val m = (s % 3600) / 60
            "${h}h${m}m${s % 60}s"
        }
    }
}

/** Pager right-side `⇣12K` — hidden when the turn has not produced tokens yet. */
fun formatTurnTokens(n: Long): String {
    if (n <= 0) return ""
    return "⇣${formatTokens(n)}"
}

fun contextColor(pct: Float): Color = when {
    pct >= 95f -> Red
    pct >= 75f -> Amber
    pct >= 50f -> Green
    else -> Fg
}

fun activityLabel(
    activity: TurnActivity,
    toolTitle: String?,
    retryAttempt: Int?,
    retryMax: Int?,
): String = when (activity) {
    TurnActivity.Thinking -> "Thinking…"
    TurnActivity.Responding -> "Responding…"
    TurnActivity.Tool -> "Run ${toolTitle ?: "tool"}"
    TurnActivity.WaitingPermission -> "Waiting for you"
    TurnActivity.Compacting -> "Compacting…"
    TurnActivity.Retrying -> {
        val n = retryAttempt
        val max = retryMax
        if (n != null && max != null) "Retrying (attempt $n/$max)…"
        else if (n != null) "Retrying (attempt $n)…"
        else "Retrying…"
    }
    TurnActivity.Idle -> ""
}

fun activityColor(activity: TurnActivity): Color = when (activity) {
    TurnActivity.Thinking -> FgDim
    TurnActivity.Responding -> Green
    TurnActivity.Tool -> Amber
    TurnActivity.WaitingPermission -> Amber
    TurnActivity.Compacting -> Amber
    TurnActivity.Retrying -> Amber
    TurnActivity.Idle -> FgDim
}

private val SPINNER = charArrayOf('⠋', '⠙', '⠹', '⠸', '⠼', '⠴', '⠦', '⠧')

@Composable
fun ContextChip(
    used: Long?,
    total: Long?,
    compactHint: Boolean,
    onClick: () -> Unit,
    onCompact: () -> Unit,
) {
    if (used == null) return
    val pct = if (total != null && total > 0) {
        (used.toDouble() / total.toDouble() * 100.0).toFloat()
    } else {
        null
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            formatTokens(used),
            color = pct?.let { contextColor(it) } ?: FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
        if (compactHint) {
            TextButton(onClick = onCompact) {
                Text("compact", color = Amber, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextBreakdownSheet(
    used: Long?,
    total: Long?,
    model: String?,
    compactAt: Int,
    compactHint: Boolean,
    breakdown: ContextBreakdown,
    onDismiss: () -> Unit,
    onCompact: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pct = if (used != null && total != null && total > 0) {
        (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        null
    }
    val pctLabel = if (used != null && total != null && total > 0) {
        String.format("%.1f%%", used.toDouble() / total.toDouble() * 100.0)
    } else {
        null
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgRaised,
        contentColor = Fg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                "Context",
                color = Fg,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            Spacer(Modifier.height(10.dp))
            sheetLine("Used", used?.let { formatTokens(it) } ?: "—")
            sheetLine("Window", if (total != null && total > 0) formatTokens(total) else "—")
            if (pctLabel != null) {
                val remaining = if (used != null && total != null && total > used) {
                    " · ~${formatTokens(total - used)} free"
                } else {
                    ""
                }
                Text(
                    "$pctLabel of window$remaining",
                    color = contextColor((pct ?: 0f) * 100f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (!model.isNullOrBlank()) {
                Text(model, color = FgDim, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
            if (pct != null) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { pct },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    color = contextColor(pct * 100f),
                    trackColor = Line,
                    strokeCap = StrokeCap.Butt,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
            Spacer(Modifier.height(16.dp))
            breakdownRow("System prompt", breakdown.system, total)
            breakdownRow("Messages", breakdown.messages, total)
            val toolDetail = breakdown.toolDefs?.let { n ->
                if (n == 1L) "1 tool" else "$n tools"
            }
            breakdownRow("Tool definitions", breakdown.tools, total, toolDetail)
            breakdownRow("Free", breakdown.free, total)
            breakdown.extra.forEach { (label, detail) ->
                Text(
                    "$label  $detail",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Auto-compact at $compactAt%",
                color = if (compactHint) Amber else FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
            val stats = listOfNotNull(
                breakdown.turns?.let { "Turns: $it" },
                breakdown.toolCalls?.let { "Tool calls: $it" },
                breakdown.compactCount?.let { "Compactions: $it" },
            ).joinToString(" · ")
            if (stats.isNotEmpty()) {
                Text(
                    stats,
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (compactHint) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onCompact) {
                    Text("compact now", color = Amber, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun sheetLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = FgDim, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        Text(value, color = Fg, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}

@Composable
private fun breakdownRow(label: String, tokens: Long?, total: Long?, detail: String? = null) {
    if (tokens == null) return
    val share = if (total != null && total > 0) {
        String.format("  (%.1f%%)", tokens.toDouble() / total.toDouble() * 100.0)
    } else {
        ""
    }
    val suffix = detail?.let { " · $it" }.orEmpty()
    Text(
        "$label  ${formatTokens(tokens)} tokens$share$suffix",
        color = Fg,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

@Composable
fun TurnStatusRow(
    activity: TurnActivity,
    toolTitle: String?,
    startedAt: Long?,
    phaseAt: Long?,
    retryAttempt: Int?,
    retryMax: Int?,
    turnTokens: Long?,
    onCancel: () -> Unit,
) {
    if (activity == TurnActivity.Idle) return
    var frame by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activity) {
        while (true) {
            delay(133)
            frame = (frame + 1) % SPINNER.size
            now = System.currentTimeMillis()
        }
    }
    val spin = SPINNER[frame]
    val label = activityLabel(activity, toolTitle, retryAttempt, retryMax)
    val color = activityColor(activity)
    val phaseMs = phaseAt?.let { (now - it).coerceAtLeast(0) }
    val turnMs = startedAt?.let { (now - it).coerceAtLeast(0) }
    val phaseStr = phaseMs?.let { formatElapsed(it) }.orEmpty()
    val turnStr = turnMs?.let { formatElapsed(it) }.orEmpty()
    val tokenStr = turnTokens?.let { formatTurnTokens(it) }.orEmpty()
    val right = listOf(turnStr, tokenStr).filter { it.isNotEmpty() }.joinToString("  ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgRaised)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            listOf("$spin  $label", phaseStr).filter { it.isNotBlank() }.joinToString("  "),
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (right.isNotEmpty()) {
            Text(
                right,
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        if (activity != TurnActivity.WaitingPermission) {
            TextButton(onClick = onCancel) {
                Text("stop", color = Red, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}

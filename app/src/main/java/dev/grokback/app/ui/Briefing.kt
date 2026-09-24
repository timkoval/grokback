package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.grokback.app.data.SessionStatus
import dev.grokback.app.data.ToolStatus
import dev.grokback.app.data.TranscriptItem
import dev.grokback.app.data.TranscriptKind
import dev.grokback.app.data.TranscriptPayload

data class Briefing(
    val verb: String,
    val lines: List<String>,
    val jumpItemId: String?,
    val accentAmber: Boolean,
)

fun briefingOf(
    status: SessionStatus,
    activity: TurnActivity,
    activityTool: String?,
    pendingTool: String?,
    pendingSummary: String?,
    items: List<TranscriptItem>,
    compactHint: Boolean,
    nextRoutineHint: String?,
    topic: String?,
): Briefing {
    val verb = when {
        status == SessionStatus.AwaitingPermission || activity == TurnActivity.WaitingPermission -> "auth"
        activity == TurnActivity.Compacting -> "compacting"
        activity == TurnActivity.Retrying -> "retrying"
        activity == TurnActivity.Tool -> toolVerb(activityTool)
        activity == TurnActivity.Thinking -> "thinking"
        activity == TurnActivity.Responding -> "speaking"
        status == SessionStatus.Running -> "running"
        else -> "idle"
    }
    val lastAssist = items.asReversed().firstOrNull { it.kind == TranscriptKind.Assistant }
    val lastTool = items.asReversed().firstOrNull { it.kind == TranscriptKind.Tool }
    val toolPay = lastTool?.payload as? TranscriptPayload.Tool
    val liveTool = activity == TurnActivity.Tool ||
        toolPay?.status == ToolStatus.Running ||
        toolPay?.status == ToolStatus.Pending
    val toolLine = toolPay?.takeIf { liveTool || activity != TurnActivity.Idle }?.let { t ->
        val st = when (t.status) {
            ToolStatus.Running, ToolStatus.Pending -> "…"
            ToolStatus.Failed -> "fail"
            else -> "ok"
        }
        "tool  ${t.title}  $st"
    }
    val lines = mutableListOf<String>()
    if (pendingTool != null) {
        val sum = pendingSummary?.takeIf { it.isNotBlank() }?.let { clip(it, 80) }
        lines += if (sum != null) "auth  $pendingTool  ·  $sum" else "auth  $pendingTool"
    }
    if (topic != null) lines += "topic  $topic"
    if (toolLine != null && pendingTool == null) lines += toolLine
    if (nextRoutineHint != null) lines += "next  $nextRoutineHint"
    if (compactHint) lines += "ctx tight  ·  /compact"
    return Briefing(
        verb = verb,
        lines = lines.take(4),
        jumpItemId = lastAssist?.id ?: lastTool?.id,
        accentAmber = pendingTool != null || activity == TurnActivity.WaitingPermission,
    )
}

private fun toolVerb(title: String?): String {
    val t = title?.trim()?.lowercase().orEmpty()
    if (t.isEmpty()) return "working"
    val head = t.substringBefore(' ').substringBefore(':')
    return when {
        head.contains("bash") || head.contains("shell") -> "bash"
        head.contains("search") || head.contains("grep") || head.contains("web") -> "searching"
        head.contains("edit") || head.contains("write") -> "editing"
        head.contains("image") || head.contains("imagine") -> "drawing"
        else -> head.take(16).ifBlank { "working" }
    }
}

private fun clip(s: String, n: Int): String {
    val t = s.replace('\n', ' ').trim()
    return if (t.length <= n) t else t.take(n - 1) + "…"
}

@Composable
fun BriefingStrip(
    briefing: Briefing,
    onJump: (String?) -> Unit,
) {
    if (briefing.lines.isEmpty()) return
    val color = if (briefing.accentAmber) Amber else FgDim
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgRaised)
            .border(1.dp, if (briefing.accentAmber) Amber else Line)
            .clickable { onJump(briefing.jumpItemId) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        briefing.lines.forEach { line ->
            Text(
                line,
                color = color,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}

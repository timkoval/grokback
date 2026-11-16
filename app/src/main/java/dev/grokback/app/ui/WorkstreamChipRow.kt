package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.grokback.app.data.SessionStatus
import dev.grokback.app.data.WorkstreamCap
import dev.grokback.app.data.WorkstreamRef

@Composable
fun WorkstreamChipRow(
    streams: List<WorkstreamRef>,
    focusedId: String?,
    onFocus: (String) -> Unit,
    onParallel: () -> Unit,
    onBot: () -> Unit = {},
    onRoster: () -> Unit = {},
    compact: Boolean = false,
    showBots: Boolean = true,
) {
    if (streams.size < 2 && streams.none { it.id != "home" }) {
        // still show +p if we have a live home so parallel is reachable
    }
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = if (compact) 1.dp else 2.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
    ) {
        streams.filter { true }.forEach { ws ->
            val focused = ws.id == focusedId
            val mark = when {
                ws.pendingPerm -> "!"
                ws.status == SessionStatus.Running -> "●"
                else -> "○"
            }
            Text(
                text = "$mark ${ws.name}",
                color = if (focused) Green else FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .border(1.dp, if (focused) Green else Line)
                    .background(if (focused) BgRaised else Bg)
                    .clickable { onFocus(ws.id) }
                    .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = if (compact) 1.dp else 2.dp),
            )
        }
        if (streams.size < WorkstreamCap.LIVE) {
            Text(
                text = "+p",
                color = Amber,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier
                    .border(1.dp, Amber)
                    .clickable(onClick = onParallel)
                    .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = if (compact) 1.dp else 2.dp),
            )
        }
        if (showBots) {
            Text(
                text = "+b",
                color = Amber,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier
                    .border(1.dp, Amber)
                    .clickable(onClick = onBot)
                    .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = if (compact) 1.dp else 2.dp),
            )
            Text(
                text = "bots",
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier
                    .border(1.dp, Line)
                    .clickable(onClick = onRoster)
                    .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = if (compact) 1.dp else 2.dp),
            )
        }
    }
}

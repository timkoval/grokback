package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.grokback.app.data.WorkstreamRef

@Composable
fun BotRosterScreen(
    state: UiState,
    onOpen: (WorkstreamRef) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("BOTS", color = Green, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
            TextButton(onClick = onBack) {
                Text("back", color = FgDim, fontFamily = FontFamily.Monospace)
            }
        }
        Text(
            "/bot Name | job   ·   parked bots wait until a live chip is free",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        TextButton(onClick = onRefresh) {
            Text("refresh", color = Amber, fontFamily = FontFamily.Monospace)
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(state.bots, key = { it.id }) { row ->
                val mark = if (row.live) "●" else "○"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(row) }
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        "$mark  ${row.name}",
                        color = Fg,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    )
                    Text(
                        listOfNotNull(
                            row.agentProfile,
                            row.cwd.substringAfterLast('/'),
                            row.description?.take(60),
                        ).joinToString("  ·  "),
                        color = FgDim,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
        }
        if (state.bots.isEmpty()) {
            Text("no bots yet", color = FgDim, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        state.error?.let {
            Text(it, color = Red, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}

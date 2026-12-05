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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.grokback.app.data.ArchiveHit

@Composable
fun ArchiveScreen(
    state: UiState,
    onQuery: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (ArchiveHit) -> Unit,
    onBack: () -> Unit,
) {
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Fg,
        unfocusedTextColor = Fg,
        focusedBorderColor = Green,
        unfocusedBorderColor = Line,
        cursorColor = Green,
        focusedContainerColor = BgRaised,
        unfocusedContainerColor = BgRaised,
        focusedLabelColor = FgDim,
        unfocusedLabelColor = FgDim,
    )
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
            Text("ARCHIVES", color = Green, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
            TextButton(onClick = onBack) {
                Text("back", color = FgDim, fontFamily = FontFamily.Monospace)
            }
        }
        Text(
            "past conversations on the host · open as a parallel chip",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        OutlinedTextField(
            value = state.archiveQuery,
            onValueChange = onQuery,
            label = { Text("search", fontFamily = FontFamily.Monospace) },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, color = Fg, fontSize = 13.sp),
        )
        TextButton(onClick = onRefresh) {
            Text("refresh", color = Amber, fontFamily = FontFamily.Monospace)
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(state.archives, key = { it.sessionId }) { row ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(row) }
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        row.summary.ifBlank { row.sessionId.take(8) },
                        color = Fg,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    )
                    Text(
                        "${row.cwd.substringAfterLast('/')}  ${row.updatedAt.take(16)}  ${row.sessionId.take(8)}",
                        color = FgDim,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
        }
        if (state.archives.isEmpty()) {
            Text("no hits", color = FgDim, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        state.error?.let {
            Text(it, color = Red, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}

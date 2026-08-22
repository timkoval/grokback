package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.grokback.app.data.Filter
import dev.grokback.app.data.SessionRef
import dev.grokback.app.data.SessionStatus

@Composable
fun SessionListScreen(
    state: UiState,
    onQuery: (String) -> Unit,
    onFilter: (Filter) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (SessionRef) -> Unit,
    onNew: () -> Unit,
    onNewCwd: (String) -> Unit,
    onCreate: () -> Unit,
    onForget: () -> Unit,
    onPairing: () -> Unit,
    onSettings: () -> Unit,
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
        Text("SESSIONS  ${state.hostName}", color = Green, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
        Text(
            if (state.bridgeOk) "bridge ok" else "mode A · local cache  (set bridge url to list host sessions)",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        OutlinedTextField(
            value = state.sessionQuery,
            onValueChange = onQuery,
            label = { Text("search title / cwd", fontFamily = FontFamily.Monospace) },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, color = Fg, fontSize = 13.sp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Filter.entries.forEach { f ->
                TextButton(onClick = { onFilter(f) }) {
                    Text(
                        f.name.lowercase(),
                        color = if (state.filter == f) Green else FgDim,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            TextButton(onClick = onRefresh) { Text("refresh", color = Amber, fontFamily = FontFamily.Monospace) }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(state.filteredSessions, key = { it.id }) { row ->
                val mark = when (row.status) {
                    SessionStatus.Running -> "●"
                    SessionStatus.AwaitingPermission -> "!"
                    SessionStatus.Idle -> "○"
                    else -> "·"
                }
                val perm = if (row.pendingPerm) "  perm?" else ""
                Text(
                    "$mark  ${row.title.take(40)}\n    ${row.cwd}  ${row.id.take(8)}$perm",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Line)
                        .clickable { onOpen(row) }
                        .padding(8.dp),
                )
            }
        }
        if (state.creating) {
            OutlinedTextField(
                value = state.cwd,
                onValueChange = onNewCwd,
                label = { Text("cwd for new session", fontFamily = FontFamily.Monospace) },
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, color = Fg, fontSize = 13.sp),
            )
            Button(
                onClick = onCreate,
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Bg),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("session/new", fontFamily = FontFamily.Monospace) }
        } else {
            Button(
                onClick = onNew,
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Bg),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("+  new session", fontFamily = FontFamily.Monospace) }
        }
        if (state.error != null) {
            Text(state.error, color = Red, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        if (state.updateReady) {
            Text(
                "update  ${state.hostApp?.versionName}  ·  settings",
                color = Green,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSettings)
                    .padding(vertical = 4.dp),
            )
        }
        Row {
            TextButton(onClick = onPairing) { Text("hosts", color = FgDim, fontFamily = FontFamily.Monospace) }
            TextButton(onClick = onSettings) { Text("settings", color = FgDim, fontFamily = FontFamily.Monospace) }
            TextButton(onClick = onForget) { Text("forget host", color = Red, fontFamily = FontFamily.Monospace) }
        }
    }
}

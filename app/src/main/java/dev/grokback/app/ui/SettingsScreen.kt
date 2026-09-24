package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context

@Composable
fun SettingsScreen(
    state: UiState,
    onAutoScroll: (Boolean) -> Unit,
    onTts: (Boolean) -> Unit = {},
    onWorkstreamsHome: (Boolean) -> Unit = {},
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (Context) -> Unit,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("SETTINGS", color = Green, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
            TextButton(onClick = onBack) {
                Text("back", color = FgDim, fontFamily = FontFamily.Monospace)
            }
        }
        Text(
            "session",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Checkbox(
                checked = state.homeMode == "workstreams",
                onCheckedChange = onWorkstreamsHome,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    "workstreams home",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    "land on the home workstream. list opens archives. default on.",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Checkbox(
                checked = state.autoScroll,
                onCheckedChange = onAutoScroll,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    "autoscroll",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    "follow new output to the bottom. scroll up to pause; tap ↓ latest to resume.",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Checkbox(
                checked = state.ttsEnabled,
                onCheckedChange = onTts,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    "speak",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    "on-device voice for done, approval, short replies. type still works.",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
        Text(
            "app",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        Text(
            "installed  ${state.installedVersionName}  (${state.installedVersionCode})",
            color = Fg,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
        )
        val host = state.hostApp
        when {
            host == null -> Text(
                if (state.bridgeUrl.isBlank()) "pair a bridge to check host apk"
                else "host apk  unknown",
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
            !host.available -> Text(
                "host has no apk  (bridge --apk)",
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
            state.updateReady -> Text(
                "host  ${host.versionName}  (${host.versionCode})",
                color = Green,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
            )
            else -> Text(
                "host  ${host.versionName}  (${host.versionCode})  ·  up to date",
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
            )
        }
        if (state.updateBusy) {
            val total = state.updateTotal
            val pct = if (total > 0) "  ${state.updateBytes * 100 / total}%" else ""
            Text("downloading$pct", color = Amber, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        if (state.updateError != null) {
            Text(state.updateError, color = Red, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onCheckUpdate) {
                Text("check", color = FgDim, fontFamily = FontFamily.Monospace)
            }
            if (state.updateReady && !state.updateBusy) {
                Button(
                    onClick = { onInstallUpdate(ctx) },
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Bg),
                ) {
                    Text("install ${state.hostApp?.versionName}", fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

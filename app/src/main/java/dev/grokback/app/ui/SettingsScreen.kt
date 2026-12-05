package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    onTtsRate: () -> Unit = {},
    onTtsVoice: () -> Unit = {},
    onTtsPreview: () -> Unit = {},
    onHostStt: (Boolean) -> Unit = {},
    onHostPiper: (Boolean) -> Unit = {},
    onListenAfterSpeak: (Boolean) -> Unit = {},
    onWorkstreamsHome: (Boolean) -> Unit = {},
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (Context) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("SETTINGS", color = Green, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
            TextButton(onClick = onBack) {
                Text("back", color = FgDim, fontFamily = FontFamily.Monospace)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(BgRaised)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppUpdateBlock(state, onCheckUpdate, onInstallUpdate)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
                    "auto: first sentences of a reply, approval. tap read for the full message. works if this is off.",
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
                checked = state.listenAfterSpeak,
                onCheckedChange = onListenAfterSpeak,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    "listen after speak",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    "after a voice reply (or an approval prompt) is read, arm the mic. uncheck and tap mic yourself.",
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
        CycleRow(
            label = "rate",
            value = dev.grokback.app.voice.SpeakLine.rateLabel(state.ttsRate),
            hint = "slow / normal / fast. tap to cycle.",
            onCycle = onTtsRate,
        )
        if (!(state.hostPiper && state.piperAvailable)) {
            CycleRow(
                label = "voice",
                value = state.ttsVoices.find { it.name == state.ttsVoice }?.label ?: "system",
                hint = "on-device android voices. tap to cycle. test speaks a sample.",
                onCycle = onTtsVoice,
            )
        }
        Text(
            "test",
            color = Green,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onTtsPreview).padding(vertical = 2.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Checkbox(
                checked = state.hostStt,
                onCheckedChange = onHostStt,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    "host whisper",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    if (state.whisperAvailable) {
                        "mic records on the phone, ${state.whisperModel.ifBlank { "ggml-small" }} transcribes on the host. tap mic to start, tap again to send. uncheck for android speech."
                    } else {
                        "host has no whisper model yet. mic uses android speech. pair the bridge after installing ggml-base."
                    },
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
                checked = state.hostPiper,
                onCheckedChange = onHostPiper,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    "host piper",
                    color = Fg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    if (state.piperAvailable) {
                        "speak and read use ${state.piperVoice.ifBlank { "piper" }} on the host. uncheck for android tts."
                    } else {
                        "host has no piper voices yet. speak uses android tts."
                    },
                    color = FgDim,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
        }
    }
}

@Composable
private fun AppUpdateBlock(
    state: UiState,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (Context) -> Unit,
) {
    val ctx = LocalContext.current
    val host = state.hostApp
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
    when {
        host == null -> Text(
            if (state.bridgeUrl.isBlank()) "pair a bridge to check host apk"
            else "host apk  unknown  ·  tap check",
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
            fontSize = 12.sp,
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

@Composable
private fun CycleRow(label: String, value: String, hint: String, onCycle: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCycle)
            .padding(vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = Fg, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
            Text(value, color = Green, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
        }
        Text(hint, color = FgDim, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
    }
}

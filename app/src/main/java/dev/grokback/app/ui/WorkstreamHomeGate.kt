package dev.grokback.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WorkstreamHomeGate(
    connecting: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onPairing: () -> Unit,
    onSettings: () -> Unit,
    onArchives: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (connecting) "opening home…" else (error ?: "home"),
            color = if (error != null && !connecting) Amber else FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
        )
        if (!connecting) {
            TextButton(onClick = onRetry) {
                Text("retry", color = Green, fontFamily = FontFamily.Monospace)
            }
            TextButton(onClick = onPairing) {
                Text("pairing / scan QR", color = Green, fontFamily = FontFamily.Monospace)
            }
            TextButton(onClick = onSettings) {
                Text("settings", color = FgDim, fontFamily = FontFamily.Monospace)
            }
            TextButton(onClick = onArchives) {
                Text("archives", color = FgDim, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

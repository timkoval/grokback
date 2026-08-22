package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PairingScreen(
    state: UiState,
    onHostName: (String) -> Unit,
    onWsUrl: (String) -> Unit,
    onSecret: (String) -> Unit,
    onCwd: (String) -> Unit,
    onLoadId: (String) -> Unit,
    onAlwaysApprove: (Boolean) -> Unit,
    onBridgeUrl: (String) -> Unit,
    onBridgeToken: (String) -> Unit,
    onBiometric: (Boolean) -> Unit,
    onScan: () -> Unit,
    onConnect: () -> Unit,
) {
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Fg,
        unfocusedTextColor = Fg,
        focusedBorderColor = Green,
        unfocusedBorderColor = Line,
        focusedLabelColor = FgDim,
        unfocusedLabelColor = FgDim,
        cursorColor = Green,
        focusedContainerColor = BgRaised,
        unfocusedContainerColor = BgRaised,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "GROKBACK",
            color = Green,
            fontFamily = FontFamily.Monospace,
            fontSize = 18.sp,
        )
        Text(
            "pair a grok agent serve  ·  tui remote  ·  unofficial",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
        Field("host name", state.hostName, fieldColors, onHostName)
        Field("ws url  (host:2419 or ws://…/ws)", state.wsUrl, fieldColors, onWsUrl)
        OutlinedTextField(
            value = state.secret,
            onValueChange = onSecret,
            label = { Text("secret", fontFamily = FontFamily.Monospace) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                color = Fg,
            ),
            singleLine = true,
        )
        Field("default cwd  (used for new sessions)", state.cwd, fieldColors, onCwd)
        Field("bridge url  (optional http://host:7429)", state.bridgeUrl, fieldColors, onBridgeUrl)
        OutlinedTextField(
            value = state.bridgeToken,
            onValueChange = onBridgeToken,
            label = { Text("bridge token", fontFamily = FontFamily.Monospace) },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors,
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Fg),
            singleLine = true,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = state.alwaysApprove,
                onCheckedChange = onAlwaysApprove,
                colors = CheckboxDefaults.colors(checkedColor = Amber, uncheckedColor = FgDim),
            )
            Text(
                "always-approve  (dangerous · sends _meta.yoloMode)",
                color = Amber,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = state.biometric,
                onCheckedChange = onBiometric,
                colors = CheckboxDefaults.colors(checkedColor = Green, uncheckedColor = FgDim),
            )
            Text(
                "lock app with biometrics",
                color = Fg,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        if (state.error != null) {
            Text(state.error, color = Red, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        Button(
            onClick = onScan,
            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Bg),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("scan pairing QR", fontFamily = FontFamily.Monospace)
        }
        Button(
            onClick = onConnect,
            enabled = !state.connecting,
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Bg),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (state.connecting) "connecting…" else "pair · session list",
                fontFamily = FontFamily.Monospace,
            )
        }
        Text(
            "host:\n  grok agent serve --bind 0.0.0.0:2419 --secret \"…\"\n" +
                "  cargo run -p grokback-bridge -- --bind 0.0.0.0:7429\n" +
                "phone: ws://<tailscale>:2419/ws  + optional bridge :7429\n" +
                "do not pass --always-approve if you want the permission bar",
            color = FgDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    colors: androidx.compose.material3.TextFieldColors,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontFamily = FontFamily.Monospace) },
        modifier = Modifier.fillMaxWidth(),
        colors = colors,
        textStyle = androidx.compose.ui.text.TextStyle(
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            color = Fg,
        ),
        singleLine = true,
    )
}

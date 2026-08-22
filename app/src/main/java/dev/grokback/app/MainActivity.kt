package dev.grokback.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.grokback.app.ui.Green
import dev.grokback.app.ui.PairingScreen
import dev.grokback.app.ui.ScanQrScreen
import dev.grokback.app.ui.Screen
import dev.grokback.app.ui.GrokbackTheme
import dev.grokback.app.ui.SessionListScreen
import dev.grokback.app.ui.SessionScreen
import dev.grokback.app.ui.SessionViewModel
import dev.grokback.app.ui.SettingsScreen
import dev.grokback.app.ui.Bg

class MainActivity : FragmentActivity() {
    private val vm: SessionViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GrokbackTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                LaunchedEffect(state.biometric, state.unlocked) {
                    if (state.biometric && !state.unlocked) promptUnlock()
                }
                val camPerm = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    if (granted) vm.startScan() else vm.cancelScan()
                }
                Box(Modifier.safeDrawingPadding().fillMaxSize().background(Bg)) {
                    if (state.biometric && !state.unlocked) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { promptUnlock() }) {
                                Text("unlock grokback", color = Green, fontFamily = FontFamily.Monospace)
                            }
                        }
                    } else when (state.screen) {
                        Screen.Pairing -> PairingScreen(
                            state = state,
                            onHostName = vm::onHostName,
                            onWsUrl = vm::onWsUrl,
                            onSecret = vm::onSecret,
                            onCwd = vm::onCwd,
                            onLoadId = vm::onLoadId,
                            onAlwaysApprove = vm::onAlwaysApprove,
                            onBridgeUrl = vm::onBridgeUrl,
                            onBridgeToken = vm::onBridgeToken,
                            onBiometric = vm::onBiometric,
                            onScan = {
                                if (checkSelfPermission(Manifest.permission.CAMERA) ==
                                    PackageManager.PERMISSION_GRANTED
                                ) {
                                    vm.startScan()
                                } else {
                                    camPerm.launch(Manifest.permission.CAMERA)
                                }
                            },
                            onConnect = vm::pair,
                        )
                        Screen.Scan -> ScanQrScreen(
                            onResult = vm::applyQr,
                            onCancel = vm::cancelScan,
                        )
                        Screen.Home -> SessionListScreen(
                            state = state,
                            onQuery = vm::onQuery,
                            onFilter = vm::onFilter,
                            onRefresh = vm::refreshSessions,
                            onOpen = vm::openSession,
                            onNew = vm::beginCreate,
                            onNewCwd = vm::onCwd,
                            onCreate = vm::createSession,
                            onForget = vm::forgetHost,
                            onPairing = vm::disconnect,
                            onSettings = vm::openSettings,
                        )
                        Screen.Settings -> SettingsScreen(
                            state = state,
                            onAutoScroll = vm::onAutoScroll,
                            onCheckUpdate = vm::checkAppUpdate,
                            onInstallUpdate = vm::installHostApk,
                            onBack = vm::closeSettings,
                        )
                        Screen.Session -> SessionScreen(
                            state = state,
                            onComposer = vm::onComposer,
                            onSend = vm::send,
                            onCancel = vm::cancelTurn,
                            onDecide = vm::decidePermission,
                            onToggleTool = vm::toggleTool,
                            onTogglePerm = vm::togglePermExpand,
                            onBack = vm::backToList,
                            onFont = vm::onFont,
                            onTab = vm::onTab,
                            onArtifact = vm::openArtifact,
                            onClosePreview = vm::closePreview,
                            onSlash = vm::runSlash,
                            onClosePalette = vm::closePalette,
                            onVoice = vm::onVoiceFinal,
                            onLoadOlder = vm::loadOlder,
                            onConsumedScroll = vm::consumedScrollAnchor,
                            onOpenContext = vm::openContextSheet,
                            onCloseContext = vm::closeContextSheet,
                        )
                    }
                }
            }
        }
    }

    private fun promptUnlock() {
        val mgr = BiometricManager.from(this)
        val can = mgr.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            vm.unlock()
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    vm.unlock()
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Grokback")
                .setSubtitle("Unlock to reach the paired host")
                .setNegativeButtonText("cancel")
                .build(),
        )
    }
}

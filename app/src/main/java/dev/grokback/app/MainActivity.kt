package dev.grokback.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.view.KeyEvent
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import dev.grokback.app.ui.FgDim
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
import dev.grokback.app.ui.ArchiveScreen
import dev.grokback.app.ui.KnowledgeScreen
import dev.grokback.app.ui.BotRosterScreen
import dev.grokback.app.ui.SessionListScreen
import dev.grokback.app.ui.CoverSession
import dev.grokback.app.ui.SessionScreen
import dev.grokback.app.ui.SessionViewModel
import dev.grokback.app.ui.Shell
import dev.grokback.app.ui.rememberFormFactor
import dev.grokback.app.ui.SettingsScreen
import dev.grokback.app.ui.WorkstreamHomeGate
import dev.grokback.app.ui.Bg

class MainActivity : FragmentActivity() {
    private val vm: SessionViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Do not set SplashScreen.OnExitAnimationListener. On MIUI that
        // callback often never runs, and setting it disables the default
        // dismiss path — the starting window stays forever (black screen,
        // firstWindowDrawn=false, only "Splash Screen" in dumpsys).
        intent?.getStringExtra("workstreamId")?.let { vm.focusWorkstream(it) }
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
                val form = rememberFormFactor()
                val inset = if (form.shell == Shell.Cover) {
                    Modifier.windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                } else {
                    Modifier.safeDrawingPadding()
                }
                Box(inset.fillMaxSize().background(Bg)) {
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
                        Screen.Home -> if (state.homeMode == "workstreams" && !state.creating) {
                            WorkstreamHomeGate(
                                connecting = state.connecting,
                                error = state.error,
                                onRetry = vm::openHomeWorkstream,
                                onPairing = vm::disconnect,
                                onSettings = vm::openSettings,
                                onArchives = vm::openArchives,
                            )
                        } else SessionListScreen(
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
                        Screen.Bots -> BotRosterScreen(
                            state = state,
                            onOpen = { vm.focusWorkstream(it.id) },
                            onRefresh = vm::refreshBots,
                            onBack = vm::closeBots,
                        )
                        Screen.Archives -> ArchiveScreen(
                            state = state,
                            onQuery = vm::onArchiveQuery,
                            onRefresh = vm::refreshArchives,
                            onOpen = vm::openArchive,
                            onBack = vm::closeArchives,
                        )
                        Screen.Knowledge -> KnowledgeScreen(
                            state = state,
                            onQuery = vm::onKnowledgeQuery,
                            onRefresh = vm::refreshKnowledge,
                            onOpen = vm::pinKnowledge,
                            onBack = vm::closeKnowledge,
                        )
                        Screen.Settings -> SettingsScreen(
                            state = state,
                            onAutoScroll = vm::onAutoScroll,
                            onTts = vm::onTts,
                            onTtsRate = vm::onTtsRate,
                            onTtsVoice = vm::onTtsVoice,
                            onTtsPreview = vm::previewTts,
                            onHostStt = vm::onHostStt,
                            onHostPiper = vm::onHostPiper,
                            onListenAfterSpeak = vm::onListenAfterSpeak,
                            onWorkstreamsHome = vm::onWorkstreamsHome,
                            onCheckUpdate = vm::checkAppUpdate,
                            onInstallUpdate = vm::installHostApk,
                            onBack = vm::closeSettings,
                        )
                        Screen.Session -> if (form.shell == Shell.Cover) CoverSession(
                            state = state,
                            onComposer = vm::onComposer,
                            onSend = vm::send,
                            onCancel = vm::cancelTurn,
                            onDecide = vm::decidePermission,
                            onTogglePerm = vm::togglePermExpand,
                            onFocusWorkstream = vm::focusWorkstream,
                            onParallel = vm::startParallel,
                            onBot = vm::beginBotDraft,
                            onRoster = vm::openBots,
                            onSettings = vm::openSettings,
                            onInstallUpdate = vm::installHostApk,
                            onVoice = vm::onVoiceFinal,
                            onListenConsumed = vm::consumedListen,
                            onHostAudio = vm::onHostAudio,
                            onDecidePlan = vm::decidePlan,
                            onAnswerQuestion = vm::answerQuestion,
                            onCancelQuestion = vm::cancelQuestion,
                            onLoadOlder = vm::loadOlder,
                            onToggleTool = vm::toggleTool,
                            onSpeakItem = vm::speakItem,
                        ) else SessionScreen(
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
                            onSaveArtifact = vm::saveArtifact,
                            onShareArtifact = vm::shareArtifact,
                            onOpenSavedArtifact = vm::openSavedArtifact,
                            onClosePreview = vm::closePreview,
                            onSlash = vm::runSlash,
                            onClosePalette = vm::closePalette,
                            onVoice = vm::onVoiceFinal,
                            onLoadOlder = vm::loadOlder,
                            onConsumedScroll = vm::consumedScrollAnchor,
                            onOpenContext = vm::openContextSheet,
                            onCloseContext = vm::closeContextSheet,
                            onFocusWorkstream = vm::focusWorkstream,
                            onParallel = vm::startParallel,
                            onBot = vm::beginBotDraft,
                            onRoster = vm::openBots,
                            onSettings = vm::openSettings,
                            onInstallUpdate = vm::installHostApk,
                            onAttach = vm::queueAttachment,
                            onDropAttach = vm::dropAttachment,
                            onPinMcp = vm::pinMcp,
                            onDropMcp = vm::dropMcp,
                            onOpenMcp = vm::openMcpPalette,
                            onKnowledge = vm::openKnowledge,
                            onJumpBriefing = vm::jumpToBriefing,
                            onListenConsumed = vm::consumedListen,
                            onSpeakItem = vm::speakItem,
                            onHostAudio = vm::onHostAudio,
                            onDecidePlan = vm::decidePlan,
                            onAnswerQuestion = vm::answerQuestion,
                            onCancelQuestion = vm::cancelQuestion,
                            flexHingeTopPx = if (form.shell == Shell.Flex) form.hingeTopPx else 0,
                            flexHingeHeightPx = if (form.shell == Shell.Flex) form.hingeHeightPx else 0,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("workstreamId")?.let { vm.focusWorkstream(it) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val s = vm.state.value
        if (s.screen != Screen.Session) return super.onKeyDown(keyCode, event)
        if (event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_C) {
            vm.cancelTurn()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            vm.closePalette()
            vm.closeContextSheet()
            return true
        }
        if (s.composer.isNotEmpty() || s.paletteOpen) {
            return super.onKeyDown(keyCode, event)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_1,
            KeyEvent.KEYCODE_2,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4,
            -> {
                vm.focusWorkstreamAt(keyCode - KeyEvent.KEYCODE_1)
                return true
            }
            KeyEvent.KEYCODE_LEFT_BRACKET -> {
                vm.cycleWorkstream(-1)
                return true
            }
            KeyEvent.KEYCODE_RIGHT_BRACKET -> {
                vm.cycleWorkstream(1)
                return true
            }
            else -> return super.onKeyDown(keyCode, event)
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

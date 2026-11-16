package dev.grokback.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.max
import kotlin.math.min

enum class Shell {
    /** Tall inner display — current SessionScreen. */
    Inner,
    /** Flip FlexWindow / square short cover. */
    Cover,
    /** Half-open inner: hinge separates transcript from composer. */
    Flex,
}

data class FormFactor(
    val shell: Shell,
    val hingeTopPx: Int = 0,
    val hingeHeightPx: Int = 0,
)

fun classifyShell(
    displayId: Int,
    widthDp: Int,
    heightDp: Int,
    foldingHalfOpen: Boolean,
    separating: Boolean,
): Shell {
    if (foldingHalfOpen && separating) return Shell.Flex
    val coverDisplay = displayId != Display.DEFAULT_DISPLAY
    val short = min(widthDp, heightDp)
    val long = max(widthDp, heightDp)
    val square = short > 0 && long.toFloat() / short <= 1.45f
    // Flip 8 FlexWindow is ~square and under ~600 dp; inner is tall (~2:1).
    val coverSize = square && long < 600
    return if (coverDisplay || coverSize) Shell.Cover else Shell.Inner
}

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
fun rememberFormFactor(): FormFactor {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    var folding by remember { mutableStateOf<FoldingFeature?>(null) }
    val activity = context.findActivity()
    LaunchedEffect(activity) {
        if (activity == null) return@LaunchedEffect
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collectLatest { info ->
            folding = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        }
    }
    val displayId = if (Build.VERSION.SDK_INT >= 30) {
        context.display?.displayId ?: Display.DEFAULT_DISPLAY
    } else {
        @Suppress("DEPRECATION")
        activity?.windowManager?.defaultDisplay?.displayId ?: Display.DEFAULT_DISPLAY
    }
    val feat = folding
    val half = feat?.state == FoldingFeature.State.HALF_OPENED
    val sep = feat?.isSeparating == true
    val shell = classifyShell(displayId, config.screenWidthDp, config.screenHeightDp, half, sep)
    val bounds = feat?.bounds
    return FormFactor(
        shell = shell,
        hingeTopPx = bounds?.top ?: 0,
        hingeHeightPx = bounds?.height() ?: 0,
    )
}

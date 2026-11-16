package dev.grokback.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** GrokNight — same RGB as `xai-grok-pager-render` `Theme::groknight()`. */
val Bg = Color(0xFF141414)
/** SPEC §6 chrome / status bar (not the transcript). */
val ChromeBg = Color(0xFF0B0D10)
val BgRaised = Color(0xFF1C1C1C)
val Fg = Color(0xFFE1E1E1)
val FgDim = Color(0xFF6C6C6C)
val Green = Color(0xFF9ECE6A)
val Amber = Color(0xFFE0AF68)
val Red = Color(0xFFF7768E)
val Line = Color(0xFF323237)
val GrokAccent = Color(0xFFBB9AF7)
val YouBg = Color(0xFF102018)
val GrokBg = Color(0xFF141414)
val PromptBg = Color(0xFF242424)
val PromptAccent = Color(0xFFC8C8C8)
val MdCodeBg = Color(0xFF1C1C1C)
val MdCodeFg = Color(0xFF3A95AB)
val MdLink = Color(0xFF7AA6DA)
val MdQuote = Color(0xFF6C6C6C)
val MdH1 = Color(0xFF1ABC9C)
val MdH2 = Color(0xFF7AA2F7)
val MdH3 = Color(0xFF9D7CD8)

private val Colors = darkColorScheme(
    background = Bg,
    surface = BgRaised,
    onBackground = Fg,
    onSurface = Fg,
    primary = Green,
    onPrimary = Bg,
    error = Red,
    outline = Line,
)

@Composable
fun GrokbackTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        typography = MaterialTheme.typography.copy(
            bodyMedium = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                color = Fg,
            ),
        ),
        content = content,
    )
}

/** Session chrome taps. Material TextButton is 48 dp and wraps the status line on ~400 dp. */
@Composable
fun CompactChrome(
    minInteractive: Dp = 32.dp,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalMinimumInteractiveComponentSize provides minInteractive,
        content = content,
    )
}

@Composable
fun ChromeTap(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        label,
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

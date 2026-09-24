package dev.grokback.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import dev.grokback.app.acp.BridgeClient
import java.net.URLEncoder

object HostMedia {
    fun isRaster(path: String): Boolean {
        val ext = path.substringBefore('?').substringAfterLast('.', "").lowercase()
        return ext in RASTER
    }

    fun isImage(path: String): Boolean {
        val ext = path.substringBefore('?').substringAfterLast('.', "").lowercase()
        return ext in RASTER || ext == "svg"
    }

    fun mime(path: String): String = when (path.substringBefore('?').substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "html", "htm" -> "text/html"
        "md" -> "text/markdown"
        "txt" -> "text/plain"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }

    fun request(
        context: Context,
        src: String,
        bridgeUrl: String,
        bridgeToken: String,
    ): ImageRequest {
        val trimmed = src.trim().removePrefix("file://")
        val auth: Boolean
        val data: Any = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") ||
                trimmed.startsWith("data:") -> {
                auth = false
                trimmed
            }
            trimmed.startsWith("/") && bridgeUrl.isNotBlank() -> {
                auth = bridgeToken.isNotBlank()
                val enc = URLEncoder.encode(trimmed, "UTF-8")
                BridgeClient.join(bridgeUrl, "/v1/artifacts/$enc")
            }
            else -> {
                auth = false
                trimmed
            }
        }
        return ImageRequest.Builder(context)
            .data(data)
            .crossfade(true)
            .apply {
                if (auth) addHeader("Authorization", "Bearer $bridgeToken")
            }
            .build()
    }

    private val RASTER = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")
}

@Composable
fun HostImage(
    src: String,
    alt: String,
    bridgeUrl: String,
    bridgeToken: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val req = HostMedia.request(context, src, bridgeUrl, bridgeToken)
    SubcomposeAsyncImage(
        model = req,
        contentDescription = alt.ifBlank { "image" },
        contentScale = ContentScale.FillWidth,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 80.dp, max = 360.dp)
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, Line, RoundedCornerShape(4.dp))
            .background(BgRaised),
        loading = {
            Text(
                "loading image…",
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.padding(12.dp),
            )
        },
        error = {
            Text(
                alt.ifBlank { src.substringAfterLast('/') },
                color = FgDim,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.padding(12.dp),
            )
        },
    )
}

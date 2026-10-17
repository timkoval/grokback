package dev.grokback.app.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File

data class ArtifactSaveResult(
    val ok: Boolean,
    val message: String,
    val uri: Uri? = null,
)

object ArtifactSave {
    private const val SUBDIR = "Grokback"

    fun saveToDownloads(
        ctx: Context,
        filename: String,
        mime: String,
        bytes: ByteArray,
    ): ArtifactSaveResult {
        val name = ArtifactIndex.downloadName(filename)
        val type = mime.ifBlank { "application/octet-stream" }
        val uri = if (Build.VERSION.SDK_INT >= 29) {
            insertMediaStore(ctx, name, type, bytes)
        } else {
            writePublicDownloads(name, bytes)
        }
        if (uri != null) {
            return ArtifactSaveResult(
                ok = true,
                message = "saved  $SUBDIR/$name  ·  tap to open",
                uri = uri,
            )
        }
        val shared = writeCache(ctx, name, bytes) ?: return ArtifactSaveResult(
            ok = false,
            message = "save failed · $name",
        )
        return ArtifactSaveResult(
            ok = true,
            message = "saved to app cache · $name  ·  tap to open",
            uri = shared,
        )
    }

    fun share(ctx: Context, filename: String, mime: String, bytes: ByteArray): ArtifactSaveResult {
        val name = ArtifactIndex.downloadName(filename)
        val uri = writeCache(ctx, name, bytes) ?: return ArtifactSaveResult(
            ok = false,
            message = "share failed · $name",
        )
        val type = mime.ifBlank { "application/octet-stream" }
        val send = Intent(Intent.ACTION_SEND).apply {
            this.type = type
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Share $name").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            ctx.startActivity(chooser)
            ArtifactSaveResult(ok = true, message = "share  $name", uri = uri)
        }.getOrElse {
            ArtifactSaveResult(ok = false, message = "share failed · $name")
        }
    }

    fun open(ctx: Context, uri: Uri, mime: String, filename: String = "artifact") {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifBlank { ctx.contentResolver.getType(uri) } ?: "*/*")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val chooser = Intent.createChooser(view, "Open $filename").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(chooser)
    }

    @RequiresApi(29)
    private fun insertMediaStore(
        ctx: Context,
        name: String,
        mime: String,
        bytes: ByteArray,
    ): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/$SUBDIR",
            )
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        return runCatching {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: error("no stream")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            uri
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun writePublicDownloads(name: String, bytes: ByteArray): Uri? {
        val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(root, SUBDIR).apply { mkdirs() }
        val file = File(dir, name)
        return runCatching {
            file.outputStream().use { it.write(bytes) }
            Uri.fromFile(file)
        }.getOrNull()
    }

    private fun writeCache(ctx: Context, name: String, bytes: ByteArray): Uri? {
        val dir = File(ctx.cacheDir, "artifacts").apply { mkdirs() }
        val file = File(dir, name)
        return runCatching {
            file.outputStream().use { it.write(bytes) }
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        }.getOrNull()
    }
}

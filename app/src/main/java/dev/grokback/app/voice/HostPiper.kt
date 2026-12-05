package dev.grokback.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

/** Play a host-Piper WAV. Stop drops the current clip. */
class HostPiper(context: Context) {
    private val app = context.applicationContext
    private var player: MediaPlayer? = null

    fun play(wav: ByteArray, then: (() -> Unit)? = null) {
        stop()
        if (wav.size < 44) {
            then?.invoke()
            return
        }
        val f = File(app.cacheDir, "gb-piper.wav")
        f.writeBytes(wav)
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener {
                then?.invoke()
                mp.release()
                if (player === mp) player = null
            }
            mp.setOnErrorListener { _, _, _ ->
                then?.invoke()
                mp.release()
                if (player === mp) player = null
                true
            }
            mp.prepare()
            mp.start()
        } catch (_: Exception) {
            mp.release()
            if (player === mp) player = null
            then?.invoke()
        }
    }

    fun stop() {
        val mp = player
        player = null
        try {
            mp?.stop()
        } catch (_: Exception) {
        }
        try {
            mp?.release()
        } catch (_: Exception) {
        }
    }
}

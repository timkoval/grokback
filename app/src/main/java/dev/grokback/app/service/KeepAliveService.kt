package dev.grokback.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.grokback.app.MainActivity

/**
 * Foreground service while a session is running or awaiting permission (SPEC §13).
 * Does not kill the host agent when the UI is backgrounded.
 */
class KeepAliveService : Service() {
    private var workstreamId: String? = null
    private var acpSessionId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val n = notification("Grokback attached")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "Grokback attached"
        workstreamId = intent?.getStringExtra(EXTRA_WS) ?: workstreamId
        acpSessionId = intent?.getStringExtra(EXTRA_ACP) ?: acpSessionId
        val high = intent?.getBooleanExtra(EXTRA_HIGH, false) == true
        if (high) ensurePermChannel()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(if (high) PERM_ID else NOTIF_ID, notification(text, high))
        return START_STICKY
    }

    private fun notification(text: String, high: Boolean = false): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            workstreamId?.let { putExtra("workstreamId", it) }
            acpSessionId?.let { putExtra("acpSessionId", it) }
        }
        val launch = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, if (high) CHANNEL_PERM else CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return b.setContentTitle("Grokback")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentIntent(launch)
            .setOngoing(true)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Session", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun ensurePermChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PERM, "Permissions", NotificationManager.IMPORTANCE_HIGH),
        )
    }

    companion object {
        private const val CHANNEL = "grokback-session"
        private const val CHANNEL_PERM = "grokback-perm"
        private const val NOTIF_ID = 7
        private const val PERM_ID = 8
        const val EXTRA_TEXT = "text"
        const val EXTRA_WS = "workstreamId"
        const val EXTRA_ACP = "acpSessionId"
        const val EXTRA_HIGH = "high"

        fun start(
            ctx: Context,
            text: String,
            workstreamId: String? = null,
            acpSessionId: String? = null,
            high: Boolean = false,
        ) {
            val i = Intent(ctx, KeepAliveService::class.java)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_HIGH, high)
            workstreamId?.let { i.putExtra(EXTRA_WS, it) }
            acpSessionId?.let { i.putExtra(EXTRA_ACP, it) }
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, KeepAliveService::class.java))
        }
    }
}

package dev.grokback.app.cover

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.grokback.app.MainActivity
import dev.grokback.app.R

class LastReplyWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> manager.updateAppWidget(id, views(context)) }
    }

    companion object {
        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, LastReplyWidget::class.java))
            if (ids.isEmpty()) return
            ids.forEach { id -> mgr.updateAppWidget(id, views(ctx)) }
        }

        private fun views(ctx: Context): RemoteViews {
            val open = PendingIntent.getActivity(
                ctx,
                0,
                Intent(ctx, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return RemoteViews(ctx.packageName, R.layout.widget_last_reply).apply {
                setTextViewText(R.id.widget_host, LastReplyStore.host(ctx))
                setTextViewText(R.id.widget_status, LastReplyStore.status(ctx))
                setTextViewText(R.id.widget_body, LastReplyStore.text(ctx))
                setOnClickPendingIntent(R.id.widget_root, open)
            }
        }
    }
}

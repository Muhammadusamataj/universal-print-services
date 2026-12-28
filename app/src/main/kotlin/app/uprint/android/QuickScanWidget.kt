package app.uprint.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home screen widget offering 1-tap Scan, ID Card Copy, and Counter Mode shortcuts. */
class QuickScanWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_quick_scan)
            views.setOnClickPendingIntent(R.id.widget_btn_scan, shortcutIntent(context, "scan", 101))
            views.setOnClickPendingIntent(R.id.widget_btn_id, shortcutIntent(context, "id_card", 102))
            views.setOnClickPendingIntent(R.id.widget_btn_counter, shortcutIntent(context, "counter", 103))
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    private fun shortcutIntent(context: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = Intent.ACTION_VIEW
            putExtra("extra_shortcut", action)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

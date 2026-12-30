package com.suyi.fit.platform

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.suyi.fit.FitApp
import com.suyi.fit.MainActivity
import com.suyi.fit.R

/**
 * 原生桌面 / 锁屏小组件（支持 widgetCategory="home_screen|keyguard"）。
 * 兼容 Android 16 支持锁屏小组件的设备；不支持的 OEM 仍可作为桌面实时训练小组件使用。
 */
class FitWorkoutWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val snapshot = (context.applicationContext as? FitApp)?.notifications?.widgetSnapshot()
        for (widgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(widgetId, buildRemoteViews(context, snapshot))
        }
    }

    companion object {
        data class WidgetSnapshot(
            val eyebrow: String,
            val title: String,
            val detail: String,
            val primaryLabel: String,
            val primaryUri: Uri?,
            val secondaryLabel: String?,
            val secondaryUri: Uri?
        )

        fun updateAll(context: Context, snapshot: WidgetSnapshot?) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, FitWorkoutWidgetProvider::class.java))
            }.getOrNull() ?: return
            if (ids.isEmpty()) return
            val views = buildRemoteViews(context, snapshot)
            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }

        private fun buildRemoteViews(context: Context, snapshot: WidgetSnapshot?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.fit_workout_widget)
            val openPending = PendingIntent.getActivity(
                context,
                100,
                Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_TRAINING),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPending)

            if (snapshot == null) {
                views.setTextViewText(R.id.widget_eyebrow, "FIT 训练助手")
                views.setTextViewText(R.id.widget_title, "当前无进行中训练")
                views.setTextViewText(R.id.widget_detail, "点击打开 Fit 开始今日计划")
                views.setTextViewText(R.id.widget_primary_btn, "打开 Fit")
                views.setOnClickPendingIntent(R.id.widget_primary_btn, openPending)
                views.setViewVisibility(R.id.widget_secondary_btn, View.GONE)
            } else {
                views.setTextViewText(R.id.widget_eyebrow, snapshot.eyebrow)
                views.setTextViewText(R.id.widget_title, snapshot.title)
                views.setTextViewText(R.id.widget_detail, snapshot.detail)
                views.setTextViewText(R.id.widget_primary_btn, snapshot.primaryLabel)
                val primaryPi = snapshot.primaryUri?.let { uri ->
                    PendingIntent.getBroadcast(
                        context,
                        101,
                        Intent(context, TrainingReceiver::class.java).setData(uri),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                } ?: openPending
                views.setOnClickPendingIntent(R.id.widget_primary_btn, primaryPi)

                if (snapshot.secondaryLabel != null && snapshot.secondaryUri != null) {
                    views.setViewVisibility(R.id.widget_secondary_btn, View.VISIBLE)
                    views.setTextViewText(R.id.widget_secondary_btn, snapshot.secondaryLabel)
                    val secPi = PendingIntent.getBroadcast(
                        context,
                        102,
                        Intent(context, TrainingReceiver::class.java).setData(snapshot.secondaryUri),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_secondary_btn, secPi)
                } else {
                    views.setViewVisibility(R.id.widget_secondary_btn, View.GONE)
                }
            }
            return views
        }
    }
}

package ru.achinsk.schedule

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

class TeacherWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "ru.achinsk.schedule.ACTION_REFRESH_WIDGET"

        fun updateAllWidgets(context: Context, fetchFromNetwork: Boolean = false) {
            Thread {
                if (fetchFromNetwork) {
                    TeacherScheduleHelper.fetchAndCacheJson(context)
                }
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, TeacherWidgetProvider::class.java))
                for (id in ids) {
                    updateSingleWidget(context, manager, id)
                }
            }.start()
        }

        fun updateSingleWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val state = TeacherScheduleHelper.buildWidgetState(context)
            val views = RemoteViews(context.packageName, R.layout.widget_teacher)

            views.setTextViewText(R.id.tv_teacher_name, state.teacherName)
            views.setTextViewText(R.id.tv_update_time, state.updateTime)
            views.setTextViewText(R.id.tv_status_badge, state.statusBadge)
            views.setTextColor(R.id.tv_status_badge, state.statusColor)
            views.setTextViewText(R.id.tv_current_class, state.mainTitle)
            views.setTextViewText(R.id.tv_current_room, state.mainRoom)
            views.setTextViewText(R.id.tv_current_subject, state.mainSubtitle)

            val lineIds = listOf(R.id.tv_next_1, R.id.tv_next_2, R.id.tv_next_3)
            for (i in lineIds.indices) {
                if (i < state.nextLines.size) {
                    val (lineText, isHighlight) = state.nextLines[i]
                    views.setViewVisibility(lineIds[i], View.VISIBLE)
                    views.setTextViewText(lineIds[i], lineText)
                    views.setTextColor(
                        lineIds[i],
                        if (isHighlight) 0xFFFEB2B2.toInt() else 0xFFE2E8F0.toInt()
                    )
                } else {
                    views.setViewVisibility(lineIds[i], View.GONE)
                }
            }

            val refreshIntent = Intent(context, TeacherWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context, 0, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_refresh, refreshPending)

            val openAppIntent = Intent(context, MainActivity::class.java)
            val openAppPending = PendingIntent.getActivity(
                context, 1, openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.card_current, openAppPending)

            manager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAllWidgets(context, fetchFromNetwork = true)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            updateAllWidgets(context, fetchFromNetwork = true)
        }
    }
}

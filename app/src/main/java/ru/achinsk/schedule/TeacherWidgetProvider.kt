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
        const val ACTION_SELECT_DAY = "ru.achinsk.schedule.ACTION_SELECT_DAY"
        const val EXTRA_DAY = "extra_day"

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
            views.setTextViewText(R.id.tv_day_status, state.dayStatusText)
            views.setTextColor(R.id.tv_day_status, state.statusColor)

            // Кнопки дней недели (Пн = 1 .. Сб = 6)
            val dayBtnIds = listOf(
                R.id.btn_day_1, R.id.btn_day_2, R.id.btn_day_3,
                R.id.btn_day_4, R.id.btn_day_5, R.id.btn_day_6
            )
            for (i in dayBtnIds.indices) {
                val dayNum = i + 1
                val btnId = dayBtnIds[i]
                val isSelected = (dayNum == state.activeDayOfWeek)

                views.setInt(
                    btnId,
                    "setBackgroundResource",
                    if (isSelected) R.drawable.bg_day_selected else 0
                )
                views.setTextColor(
                    btnId,
                    if (isSelected) 0xFFFFFFFF.toInt() else 0xFFA0AEC0.toInt()
                )

                val dayIntent = Intent(context, TeacherWidgetProvider::class.java).apply {
                    action = ACTION_SELECT_DAY
                    putExtra(EXTRA_DAY, dayNum)
                }
                val dayPending = PendingIntent.getBroadcast(
                    context, 100 + dayNum, dayIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(btnId, dayPending)
            }

            // Список до 9 уроков с выделением текущего
            val lessonIds = listOf(
                R.id.tv_lesson_1, R.id.tv_lesson_2, R.id.tv_lesson_3,
                R.id.tv_lesson_4, R.id.tv_lesson_5, R.id.tv_lesson_6,
                R.id.tv_lesson_7, R.id.tv_lesson_8, R.id.tv_lesson_9
            )
            for (i in lessonIds.indices) {
                val tvId = lessonIds[i]
                if (i < state.rows.size) {
                    val row = state.rows[i]
                    views.setViewVisibility(tvId, View.VISIBLE)
                    views.setTextViewText(tvId, row.text)

                    views.setInt(
                        tvId,
                        "setBackgroundResource",
                        if (row.isCurrent) R.drawable.bg_lesson_current else 0
                    )

                    val textColor = when {
                        row.isAlert -> 0xFFFEB2B2.toInt()
                        row.isCurrent -> 0xFFFFFFFF.toInt()
                        row.isPast -> 0xFF718096.toInt()
                        else -> 0xFFE2E8F0.toInt()
                    }
                    views.setTextColor(tvId, textColor)
                } else {
                    views.setViewVisibility(tvId, View.GONE)
                }
            }

            // Клик на ↻ сбрасывает день на «Сегодня» и обновляет данные из сети
            val refreshIntent = Intent(context, TeacherWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context, 0, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_refresh, refreshPending)

            // Клик по имени учителя или статусной строке открывает настройки
            val openAppIntent = Intent(context, MainActivity::class.java)
            val openAppPending = PendingIntent.getActivity(
                context, 1, openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.tv_teacher_name, openAppPending)
            views.setOnClickPendingIntent(R.id.tv_day_status, openAppPending)

            manager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        TeacherScheduleHelper.setSelectedDay(context, 0)
        updateAllWidgets(context, fetchFromNetwork = true)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                TeacherScheduleHelper.setSelectedDay(context, 0)
                updateAllWidgets(context, fetchFromNetwork = true)
            }
            ACTION_SELECT_DAY -> {
                val day = intent.getIntExtra(EXTRA_DAY, 0)
                if (day in 1..6) {
                    TeacherScheduleHelper.setSelectedDay(context, day)
                    updateAllWidgets(context, fetchFromNetwork = false)
                }
            }
        }
    }
}

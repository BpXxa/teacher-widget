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
            val isLight = TeacherScheduleHelper.isLightTheme(context)
            val views = RemoteViews(context.packageName, R.layout.widget_teacher)

            // Фон всего виджета и шапка
            views.setInt(
                R.id.widget_root,
                "setBackgroundResource",
                if (isLight) R.drawable.bg_widget_root_light else R.drawable.bg_widget_root
            )
            views.setTextViewText(R.id.tv_teacher_name, state.teacherName)
            views.setTextColor(R.id.tv_teacher_name, if (isLight) 0xFF1A202C.toInt() else 0xFFFFFFFF.toInt())

            views.setTextViewText(R.id.tv_update_time, state.updateTime)
            views.setTextColor(R.id.tv_update_time, if (isLight) 0xFF718096.toInt() else 0xFF8A94A6.toInt())
            views.setTextColor(R.id.btn_refresh, if (isLight) 0xFF2563EB.toInt() else 0xFF68D391.toInt())

            views.setTextViewText(R.id.tv_day_status, state.dayStatusText)
            views.setTextColor(
                R.id.tv_day_status,
                if (isLight) 0xFF2563EB.toInt() else state.statusColor
            )

            // Кнопки дней недели (Пн..Сб)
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
                val dayColor = when {
                    isSelected -> 0xFFFFFFFF.toInt()
                    isLight -> 0xFF4A5568.toInt()
                    else -> 0xFFA0AEC0.toInt()
                }
                views.setTextColor(btnId, dayColor)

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

            // Карточки уроков 1..8
            val rowIds = listOf(R.id.row_1, R.id.row_2, R.id.row_3, R.id.row_4, R.id.row_5, R.id.row_6, R.id.row_7, R.id.row_8)
            val numIds = listOf(R.id.num_1, R.id.num_2, R.id.num_3, R.id.num_4, R.id.num_5, R.id.num_6, R.id.num_7, R.id.num_8)
            val timeIds = listOf(R.id.time_1, R.id.time_2, R.id.time_3, R.id.time_4, R.id.time_5, R.id.time_6, R.id.time_7, R.id.time_8)
            val clsIds = listOf(R.id.cls_1, R.id.cls_2, R.id.cls_3, R.id.cls_4, R.id.cls_5, R.id.cls_6, R.id.cls_7, R.id.cls_8)
            val subjIds = listOf(R.id.subj_1, R.id.subj_2, R.id.subj_3, R.id.subj_4, R.id.subj_5, R.id.subj_6, R.id.subj_7, R.id.subj_8)
            val roomIds = listOf(R.id.room_1, R.id.room_2, R.id.room_3, R.id.room_4, R.id.room_5, R.id.room_6, R.id.room_7, R.id.room_8)

            for (i in rowIds.indices) {
                if (i < state.rows.size) {
                    val row = state.rows[i]
                    views.setViewVisibility(rowIds[i], View.VISIBLE)
                    views.setTextViewText(numIds[i], row.num)
                    views.setTextViewText(timeIds[i], row.time)
                    views.setTextViewText(clsIds[i], row.classTitle)
                    views.setTextViewText(subjIds[i], row.subject)
                    views.setTextViewText(roomIds[i], row.room)

                    val rowBg = when {
                        isLight && row.isCurrent -> R.drawable.bg_lesson_current_light
                        isLight && row.isAlert -> R.drawable.bg_lesson_alert_light
                        !isLight && row.isCurrent -> R.drawable.bg_lesson_current
                        else -> 0
                    }
                    views.setInt(rowIds[i], "setBackgroundResource", rowBg)

                    if (isLight) {
                        val numColor = when {
                            row.isAlert -> 0xFFD97706.toInt()
                            row.isPast -> 0xFFA0AEC0.toInt()
                            else -> 0xFF2563EB.toInt()
                        }
                        val clsColor = when {
                            row.isAlert -> 0xFFB45309.toInt()
                            row.isWindow -> 0xFF718096.toInt()
                            row.isPast -> 0xFF94A3B8.toInt()
                            else -> 0xFF1A202C.toInt()
                        }
                        views.setTextColor(numIds[i], numColor)
                        views.setTextColor(timeIds[i], 0xFF718096.toInt())
                        views.setTextColor(clsIds[i], clsColor)
                        views.setTextColor(subjIds[i], if (row.isPast) 0xFFA0AEC0.toInt() else 0xFF4A5568.toInt())

                        views.setInt(roomIds[i], "setBackgroundResource", R.drawable.bg_room_badge_light)
                        views.setTextColor(roomIds[i], if (row.isAlert) 0xFFB45309.toInt() else 0xFF1E293B.toInt())
                    } else {
                        val mainColor = when {
                            row.isAlert -> 0xFFFEB2B2.toInt()
                            row.isWindow -> 0xFF8A94A6.toInt()
                            row.isPast -> 0xFF718096.toInt()
                            else -> 0xFFFFFFFF.toInt()
                        }
                        views.setTextColor(numIds[i], mainColor)
                        views.setTextColor(timeIds[i], 0xFF8A94A6.toInt())
                        views.setTextColor(clsIds[i], mainColor)
                        views.setTextColor(subjIds[i], if (row.isPast) 0xFF5A6578.toInt() else 0xFFA0AEC0.toInt())

                        views.setInt(roomIds[i], "setBackgroundResource", R.drawable.bg_widget_room_badge)
                        views.setTextColor(roomIds[i], 0xFFFFFFFF.toInt())
                    }

                    views.setViewVisibility(roomIds[i], if (row.isWindow) View.INVISIBLE else View.VISIBLE)
                } else {
                    views.setViewVisibility(rowIds[i], View.GONE)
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

package ru.achinsk.schedule

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.widget.RemoteViews

class TeacherWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "ru.achinsk.schedule.ACTION_REFRESH_WIDGET"
        const val ACTION_SELECT_DATE = "ru.achinsk.schedule.ACTION_SELECT_DATE"
        const val EXTRA_DATE_MILLIS = "extra_date_millis"

        fun updateAllWidgets(
            context: Context,
            fetchFromNetwork: Boolean = false,
            pendingResult: BroadcastReceiver.PendingResult? = null
        ) {
            Thread {
                try {
                    if (fetchFromNetwork) {
                        TeacherScheduleHelper.fetchAndCacheJson(context)
                    }
                    val manager = AppWidgetManager.getInstance(context)
                    val ids = manager.getAppWidgetIds(ComponentName(context, TeacherWidgetProvider::class.java))
                    for (id in ids) {
                        updateSingleWidget(context, manager, id)
                    }
                } finally {
                    pendingResult?.finish()
                }
            }.start()
        }

        fun updateSingleWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val state = TeacherScheduleHelper.buildWidgetState(context)
            val isLight = TeacherScheduleHelper.isLightTheme(context)
            val views = RemoteViews(context.packageName, R.layout.widget_teacher)

            views.setInt(
                R.id.widget_root,
                "setBackgroundResource",
                if (isLight) R.drawable.bg_widget_root_light else R.drawable.bg_widget_root
            )
            views.setTextViewText(R.id.tv_teacher_name, state.teacherName)
            views.setTextColor(R.id.tv_teacher_name, if (isLight) 0xFF1A202C.toInt() else 0xFFFFFFFF.toInt())

            views.setTextViewText(R.id.tv_update_time, state.updateTime)
            views.setTextColor(R.id.tv_update_time, if (isLight) 0xFF4A5568.toInt() else 0xFFA0AEC0.toInt())
            views.setTextColor(R.id.btn_refresh, if (isLight) 0xFF2563EB.toInt() else 0xFF68D391.toInt())

            val calendarIntent = Intent(context, DatePickerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_HISTORY
            }
            val calendarPending = PendingIntent.getActivity(
                context, 2, calendarIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_calendar, calendarPending)

            val dayBtnIds = listOf(
                R.id.btn_day_1, R.id.btn_day_2, R.id.btn_day_3,
                R.id.btn_day_4, R.id.btn_day_5, R.id.btn_day_6
            )
            for (i in dayBtnIds.indices) {
                val btnId = dayBtnIds[i]
                val tab = state.dayTabs.getOrNull(i)
                val dayNum = tab?.dayNum ?: (i + 1)
                val isSelected = (dayNum == state.activeDayOfWeek)

                if (tab != null) {
                    val label = "${tab.shortName}\n${tab.dateText}"
                    val span = SpannableString(label)
                    val newlineIdx = label.indexOf('\n')
                    if (newlineIdx != -1) {
                        span.setSpan(
                            RelativeSizeSpan(0.75f),
                            newlineIdx + 1,
                            label.length,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                    views.setTextViewText(btnId, span)
                }

                views.setInt(
                    btnId,
                    "setBackgroundResource",
                    if (isSelected) R.drawable.bg_day_selected else 0
                )
                val dayColor = when {
                    isSelected -> 0xFFFFFFFF.toInt()
                    isLight -> 0xFF2D3748.toInt()
                    else -> 0xFFCBD5E0.toInt()
                }
                views.setTextColor(btnId, dayColor)

                val dayIntent = Intent(context, TeacherWidgetProvider::class.java).apply {
                    action = ACTION_SELECT_DATE
                    setPackage(context.packageName)
                    putExtra(EXTRA_DATE_MILLIS, tab?.dateMillis ?: 0L)
                }
                val dayPending = PendingIntent.getBroadcast(
                    context, 100 + dayNum, dayIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(btnId, dayPending)
            }

            val serviceIntent = Intent(context, TeacherWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.lv_lessons, serviceIntent)

            val refreshIntent = Intent(context, TeacherWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                setPackage(context.packageName)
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

            // 1. Сначала обновляем макет и запускаем перезагрузку списка
            manager.updateAppWidget(appWidgetId, views)
            manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.lv_lessons)

            // 2. Даём ListView 350 мс на заполнение элементов, затем прокручиваем к активному уроку
            val currentIdx = state.rows.indexOfFirst { it.isCurrent }
            val targetPos = if (currentIdx > 0) (currentIdx - 1).coerceAtLeast(0) else 0
            try {
                Thread.sleep(350)
                val scrollViews = RemoteViews(context.packageName, R.layout.widget_teacher)
                scrollViews.setScrollPosition(R.id.lv_lessons, targetPos)
                manager.partiallyUpdateAppWidget(appWidgetId, scrollViews)
            } catch (_: InterruptedException) {
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pendingResult = goAsync()
        updateAllWidgets(context, fetchFromNetwork = true, pendingResult = pendingResult)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                val pendingResult = goAsync()
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, TeacherWidgetProvider::class.java))
                for (id in ids) {
                    val tempViews = RemoteViews(context.packageName, R.layout.widget_teacher)
                    tempViews.setTextViewText(R.id.tv_update_time, "...")
                    manager.partiallyUpdateAppWidget(id, tempViews)
                }

                TeacherScheduleHelper.setSelectedDay(context, 0)
                updateAllWidgets(context, fetchFromNetwork = true, pendingResult = pendingResult)
            }
            ACTION_SELECT_DATE -> {
                val millis = intent.getLongExtra(EXTRA_DATE_MILLIS, 0L)
                if (millis > 0L) {
                    val pendingResult = goAsync()
                    TeacherScheduleHelper.setSelectedDate(context, millis)
                    updateAllWidgets(context, fetchFromNetwork = false, pendingResult = pendingResult)
                }
            }
        }
    }
}

package ru.achinsk.schedule

import android.content.Context
import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

private fun formatStrike(text: String, strike: Boolean): CharSequence {
    if (!strike || text.isBlank()) return text
    return SpannableString(text).apply {
        setSpan(StrikethroughSpan(), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

class TeacherWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return TeacherRemoteViewsFactory(this.applicationContext)
    }
}

class TeacherRemoteViewsFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {

    private var rows: List<LessonRowUi> = emptyList()
    private var isLight: Boolean = false

    override fun onCreate() {}

    override fun onDataSetChanged() {
        val state = TeacherScheduleHelper.buildWidgetState(context)
        rows = state.rows
        isLight = TeacherScheduleHelper.isLightTheme(context)
    }

    override fun onDestroy() {
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.item_widget_lesson)
        if (position !in rows.indices) return views

        val row = rows[position]
        views.setTextViewText(R.id.tv_num, row.num)
        views.setTextViewText(R.id.tv_time_start, row.timeStart)
        views.setTextViewText(R.id.tv_time_end, row.timeEnd)
        views.setTextViewText(R.id.tv_cls, formatStrike(row.classTitle, row.isCancelled))
        views.setTextViewText(R.id.tv_subj, formatStrike(row.subject, row.isCancelled))
        views.setTextViewText(R.id.tv_room, formatStrike(row.room, row.isCancelled))

        val rowBg = when {
            isLight && row.isCurrent -> R.drawable.bg_lesson_current_light
            !isLight && row.isCurrent -> R.drawable.bg_lesson_current
            else -> 0
        }
        views.setInt(R.id.row_container, "setBackgroundResource", rowBg)

        if (isLight) {
            val numColor = when {
                row.isCancelled -> 0xFFDC2626.toInt() // Ярко-красный для отмены
                row.isAlert -> 0xFFD97706.toInt()     // Янтарный для замены
                else -> 0xFF2563EB.toInt()
            }
            val clsColor = when {
                row.isCancelled -> 0xFFDC2626.toInt()
                row.isAlert -> 0xFFB45309.toInt()
                row.isWindow -> 0xFF4A5568.toInt()
                else -> 0xFF1A202C.toInt()
            }
            val subjColor = if (row.isCancelled) 0xFFEF4444.toInt() else 0xFF4A5568.toInt()

            views.setTextColor(R.id.tv_num, numColor)
            views.setTextColor(R.id.tv_time_start, 0xFF2D3748.toInt())
            views.setTextColor(R.id.tv_time_end, 0xFF718096.toInt())
            views.setTextColor(R.id.tv_cls, clsColor)
            views.setTextColor(R.id.tv_subj, subjColor)

            views.setInt(R.id.tv_room, "setBackgroundResource", R.drawable.bg_room_badge_light)
            views.setTextColor(R.id.tv_room, clsColor)
        } else {
            val mainColor = when {
                row.isCancelled -> 0xFFF87171.toInt() // Насыщенный красный для тёмной темы
                row.isAlert -> 0xFFFBBF24.toInt()     // Ярко-жёлтый/оранжевый для замены
                row.isWindow -> 0xFFA0AEC0.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            val subjColor = if (row.isCancelled) 0xFFFCA5A5.toInt() else 0xFFCBD5E0.toInt()

            views.setTextColor(R.id.tv_num, mainColor)
            views.setTextColor(R.id.tv_time_start, 0xFFCBD5E0.toInt())
            views.setTextColor(R.id.tv_time_end, 0xFF8A94A6.toInt())
            views.setTextColor(R.id.tv_cls, mainColor)
            views.setTextColor(R.id.tv_subj, subjColor)

            views.setInt(R.id.tv_room, "setBackgroundResource", R.drawable.bg_widget_room_badge)
            views.setTextColor(R.id.tv_room, mainColor)
        }

        views.setViewVisibility(R.id.tv_room, if (row.isWindow) View.INVISIBLE else View.VISIBLE)

        if (row.breakAfterText != null && position < rows.size - 1) {
            views.setViewVisibility(R.id.tv_break, View.VISIBLE)
            views.setTextViewText(R.id.tv_break, row.breakAfterText)
            views.setTextColor(
                R.id.tv_break,
                if (isLight) 0xFF718096.toInt() else 0xFF8A94A6.toInt()
            )
        } else {
            views.setViewVisibility(R.id.tv_break, View.GONE)
        }

        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = true
}

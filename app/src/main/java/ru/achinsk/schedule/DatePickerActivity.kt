package ru.achinsk.schedule

import android.app.Activity
import android.app.DatePickerDialog
import android.os.Bundle
import java.util.Calendar

class DatePickerActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val cal = TeacherScheduleHelper.getTargetCalendar(this)
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH)
        val day = cal.get(Calendar.DAY_OF_MONTH)

        val dialog = DatePickerDialog(
            this,
            { _, selectedYear, selectedMonth, selectedDay ->
                val picked = Calendar.getInstance().apply {
                    set(Calendar.YEAR, selectedYear)
                    set(Calendar.MONTH, selectedMonth)
                    set(Calendar.DAY_OF_MONTH, selectedDay)
                }
                TeacherScheduleHelper.setSelectedDate(this, picked.timeInMillis)
                TeacherWidgetProvider.updateAllWidgets(this, fetchFromNetwork = false)
                finish()
            },
            year,
            month,
            day
        )

        dialog.setOnCancelListener { finish() }
        dialog.setOnDismissListener { finish() }
        dialog.show()
    }
}

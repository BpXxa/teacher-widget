package ru.achinsk.schedule

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    private var teachersList = listOf<Pair<String, String>>()
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    private lateinit var etUrl: EditText
    private lateinit var spinnerTeacher: Spinner
    private lateinit var tvStatus: TextView
    private lateinit var btnSave: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_CANCELED)
        }

        buildUi()
        loadTeachers()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#141824"))
            setPadding(48, 64, 48, 48)
        }

        root.addView(TextView(this).apply {
            text = "Виджет расписания учителя"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 24)
        })

        root.addView(TextView(this).apply {
            text = "Ссылка на файл данных (nikasoft.ru):"
            textSize = 13f
            setTextColor(Color.parseColor("#A0AEC0"))
        })

        val savedUrl = TeacherScheduleHelper.getSchoolUrl(this)
            .ifBlank { "http://raspisanie.nikasoft.ru/95807346.html" }

        etUrl = EditText(this).apply {
            setText(savedUrl)
            setTextColor(Color.WHITE)
            textSize = 14f
            setBackgroundColor(Color.parseColor("#22293A"))
            setPadding(24, 20, 24, 20)
        }
        root.addView(etUrl)

        val btnReload = Button(this).apply {
            text = "Загрузить список учителей"
            setOnClickListener { loadTeachers() }
        }
        root.addView(btnReload)

        root.addView(TextView(this).apply {
            text = "Выберите фамилию учителя:"
            textSize = 13f
            setTextColor(Color.parseColor("#A0AEC0"))
            setPadding(0, 24, 0, 8)
        })

        spinnerTeacher = Spinner(this).apply {
            setBackgroundColor(Color.parseColor("#22293A"))
            setPadding(16, 16, 16, 16)
        }
        root.addView(spinnerTeacher)

        tvStatus = TextView(this).apply {
            text = "Подключение..."
            textSize = 13f
            setTextColor(Color.parseColor("#63B3ED"))
            setPadding(0, 20, 0, 24)
        }
        root.addView(tvStatus)
        val cbLightTheme = CheckBox(this).apply {
            text = "Светлая тема виджета"
            setTextColor(Color.WHITE)
            textSize = 15f
            isChecked = TeacherScheduleHelper.isLightTheme(this@MainActivity)
            setPadding(0, 0, 0, 24)
            setOnCheckedChangeListener { _, isChecked ->
                TeacherScheduleHelper.setLightTheme(this@MainActivity, isChecked)
                TeacherWidgetProvider.updateAllWidgets(this@MainActivity, fetchFromNetwork = false)
            }
        }
        root.addView(cbLightTheme)

        btnSave = Button(this).apply {
            text = "Сохранить и обновить виджет"
            setBackgroundColor(Color.parseColor("#2B6CB0"))
            setTextColor(Color.WHITE)
            isEnabled = false
            setOnClickListener { saveAndFinish(pinAfter = false) }
        }
        root.addView(btnSave)

        val btnPin = Button(this).apply {
            text = "+ Вынести виджет на рабочий стол"
            setBackgroundColor(Color.parseColor("#2F855A"))
            setTextColor(Color.WHITE)
            visibility = if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 20 }
            setOnClickListener { saveAndFinish(pinAfter = true) }
        }
        root.addView(btnPin)

        setContentView(root)
    }

    private fun loadTeachers() {
        val urlStr = etUrl.text.toString().trim()
        tvStatus.text = "Загружаем учителей..."
        btnSave.isEnabled = false

        Thread {
            try {
                TeacherScheduleHelper.saveSettings(
                    this,
                    urlStr,
                    TeacherScheduleHelper.getTeacherId(this),
                    TeacherScheduleHelper.getTeacherName(this)
                )
                val cleanJson = TeacherScheduleHelper.fetchAndCacheJson(this)
                    ?: throw Exception("Не удалось найти файл данных на странице")
                val root = JSONObject(cleanJson)

                val teachersObj = root.optJSONObject("TEACHERS") ?: JSONObject()

                val list = mutableListOf<Pair<String, String>>()
                val keys = teachersObj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val name = teachersObj.optString(id)
                    if (name.isNotBlank()) list.add(id to name)
                }
                teachersList = list.sortedBy { it.second }

                runOnUiThread {
                    spinnerTeacher.adapter = ArrayAdapter(
                        this,
                        android.R.layout.simple_spinner_dropdown_item,
                        teachersList.map { it.second }
                    )
                    val savedId = TeacherScheduleHelper.getTeacherId(this)
                    val idx = teachersList.indexOfFirst { it.first == savedId }
                    if (idx >= 0) spinnerTeacher.setSelection(idx)

                    tvStatus.text = "Готово! Найдено учителей: ${teachersList.size}"
                    btnSave.isEnabled = teachersList.isNotEmpty()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvStatus.text = "Ошибка: ${e.message}"
                }
            }
        }.start()
    }

    private fun saveAndFinish(pinAfter: Boolean) {
        val idx = spinnerTeacher.selectedItemPosition
        if (idx !in teachersList.indices) return

        val urlStr = etUrl.text.toString().trim()
        val (id, name) = teachersList[idx]

        TeacherScheduleHelper.saveSettings(this, urlStr, id, name)
        TeacherWidgetProvider.updateAllWidgets(this, fetchFromNetwork = true)
        Toast.makeText(this, "Выбран учитель: $name", Toast.LENGTH_SHORT).show()

        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        } else if (pinAfter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(AppWidgetManager::class.java)
            val provider = ComponentName(this, TeacherWidgetProvider::class.java)
            if (mgr.isRequestPinAppWidgetSupported) {
                mgr.requestPinAppWidget(provider, null, null)
            }
        }
    }
}

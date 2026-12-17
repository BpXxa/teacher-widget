package ru.achinsk.schedule

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class TeacherLesson(
    val num: Int,
    val timeStr: String,
    val startMin: Int,
    val endMin: Int,
    val className: String,
    val subject: String,
    val room: String,
    val isExchange: Boolean = false,
    val isCancelled: Boolean = false,
    val isWindow: Boolean = false
)

data class LessonRowUi(
    val num: String,
    val timeStart: String,
    val timeEnd: String,
    val classTitle: String,
    val subject: String,
    val room: String,
    val breakAfterText: String?,
    val isCurrent: Boolean,
    val isAlert: Boolean,
    val isWindow: Boolean = false
)

data class DayTabUi(
    val dayNum: Int,
    val shortName: String,
    val dateText: String,
    val dateMillis: Long
)

data class WidgetState(
    val teacherName: String,
    val updateTime: String,
    val activeDayOfWeek: Int,
    val dayTabs: List<DayTabUi>,
    val rows: List<LessonRowUi>
)

object TeacherScheduleHelper {

    private const val PREFS_NAME = "teacher_widget_prefs"

    @Volatile
    private var memoryCacheKey: String = ""
    @Volatile
    private var memoryCacheState: WidgetState? = null

    @Volatile
    private var parsedJsonStamp: String = ""
    @Volatile
    private var parsedJsonRoot: JSONObject? = null

    fun invalidateMemoryCache() {
        memoryCacheKey = ""
        memoryCacheState = null
    }

    private fun invalidateJsonCache() {
        parsedJsonStamp = ""
        parsedJsonRoot = null
        invalidateMemoryCache()
    }

    fun saveSettings(context: Context, schoolUrl: String, teacherId: String, teacherName: String) {
        invalidateMemoryCache()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("school_url", schoolUrl)
            .putString("teacher_id", teacherId)
            .putString("teacher_name", teacherName)
            .apply()
    }

    fun setSelectedDay(context: Context, dayOfWeek: Int) {
        invalidateMemoryCache()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt("selected_day", dayOfWeek)
            .putLong("selected_date_millis", 0L)
            .apply()
    }

    fun getSelectedDay(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt("selected_day", 0)
    fun setSelectedDate(context: Context, timeInMillis: Long) {
        invalidateMemoryCache()
        val cal = Calendar.getInstance().apply { this.timeInMillis = timeInMillis }
        if (cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        val dow = cal.get(Calendar.DAY_OF_WEEK) - 1
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong("selected_date_millis", cal.timeInMillis)
            .putInt("selected_day", dow)
            .apply()
    }

    fun getSelectedDateMillis(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong("selected_date_millis", 0L)

    fun getTargetCalendar(context: Context): Calendar {
        val savedMillis = getSelectedDateMillis(context)
        if (savedMillis > 0L) {
            return Calendar.getInstance().apply {
                timeInMillis = savedMillis
                if (get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
        }
        val nowCal = Calendar.getInstance()
        val todayDow = nowCal.get(Calendar.DAY_OF_WEEK).let { if (it == Calendar.SUNDAY) 7 else it - 1 }
        val savedDay = getSelectedDay(context)
        val targetDay = if (savedDay in 1..6) savedDay else (if (todayDow in 1..6) todayDow else 1)

        return (nowCal.clone() as Calendar).apply {
            val currentMonOffset = if (todayDow == 7) 1 else (1 - todayDow)
            add(Calendar.DAY_OF_YEAR, currentMonOffset + (targetDay - 1))
        }
    }

    fun buildDayTabsForDate(targetCal: Calendar): List<DayTabUi> {
        val dow = targetCal.get(Calendar.DAY_OF_WEEK).let { if (it == Calendar.SUNDAY) 7 else it - 1 }
        val monCal = (targetCal.clone() as Calendar).apply {
            val offset = if (dow == 7) 1 else (1 - dow)
            add(Calendar.DAY_OF_YEAR, offset)
        }
        val names = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб")
        val fmt = SimpleDateFormat("dd.MM", Locale.getDefault())
        return (0 until 6).map { idx ->
            val dayCal = (monCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, idx) }
            DayTabUi(
                dayNum = idx + 1,
                shortName = names[idx],
                dateText = fmt.format(dayCal.time),
                dateMillis = dayCal.timeInMillis
            )
        }
    }

    fun setLightTheme(context: Context, isLight: Boolean) {
        invalidateMemoryCache()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("is_light_theme", isLight)
            .apply()
    }

    fun isLightTheme(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("is_light_theme", false)

    fun getTeacherId(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("teacher_id", "") ?: ""

    fun getTeacherName(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("teacher_name", "Учитель") ?: "Учитель"

    fun getSchoolUrl(context: Context): String {
        val defaultUrl = "http://raspisanie.nikasoft.ru/95807346.html"
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("school_url", defaultUrl)
            ?.ifBlank { defaultUrl }
            ?: defaultUrl
    }

    fun fetchAndCacheJson(context: Context): String? {
        val urlStr = getSchoolUrl(context)
        val baseHost = "http://raspisanie.nikasoft.ru"

        return try {
            var targetUrl = urlStr
            var text = downloadText(targetUrl)

            if (targetUrl.endsWith(".html", ignoreCase = true) || text.trimStart().startsWith("<")) {
                // Ищем все подключённые скрипты на странице, исключая метрику и аналитику
                val scriptRegex = Regex("""<script[^>]+src=["']([^"']+\.js[^"']*)["']""", RegexOption.IGNORE_CASE)
                val candidates = scriptRegex.findAll(text)
                    .map { it.groupValues[1] }
                    .filterNot { it.contains("yandex", true) || it.contains("google", true) || it.contains("jquery", true) }
                    .toList()

                // Приоритет файлам со словами nika, data, rasp или цифрами
                val bestSrc = candidates.firstOrNull {
                    it.contains("nika", true) || it.contains("data", true) || Regex("""\d{5,}""").containsMatchIn(it)
                } ?: candidates.firstOrNull()

                if (bestSrc != null) {
                    targetUrl = when {
                        bestSrc.startsWith("http") -> bestSrc
                        bestSrc.startsWith("//") -> "https:$bestSrc"
                        bestSrc.startsWith("/") -> "$baseHost$bestSrc"
                        else -> targetUrl.substringBeforeLast('/') + "/" + bestSrc
                    }
                    text = downloadText(targetUrl)
                }
            }

            // Ищем JSON, начиная с присваивания переменной (var NIKA = {...}) или с первой скобки
            val assignIdx = text.indexOf('=')
            val startIdx = if (assignIdx != -1 && assignIdx < 100) {
                text.indexOf('{', assignIdx)
            } else {
                text.indexOf('{')
            }
            val endIdx = text.lastIndexOf('}')

            if (startIdx != -1 && endIdx > startIdx) {
                val cleanJson = text.substring(startIdx, endIdx + 1)
                // Проверяем, что это реально файл расписания, а не HTML/скрипт метрики
                val testObj = JSONObject(cleanJson)
                if (!testObj.has("TEACHERS") && !testObj.has("CLASSES")) {
                    return getCachedJson(context)
                }

                val nowTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Calendar.getInstance().time)
                invalidateJsonCache()
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString("cached_json", cleanJson)
                    .putString("last_update", nowTime)
                    .apply()
                cleanJson
            } else {
                getCachedJson(context)
            }
        } catch (e: Exception) {
            getCachedJson(context)
        }
    }


    private fun downloadText(initialUrl: String): String {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects < 5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: break
                    currentUrl = if (loc.startsWith("http")) loc else URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
        return ""
    }

    private fun getCachedJson(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("cached_json", null)

    private fun getOrParseRootJson(context: Context, stamp: String): JSONObject? {
        parsedJsonRoot?.let { cached ->
            if (parsedJsonStamp == stamp && stamp != "--:--") return cached
        }
        val jsonStr = getCachedJson(context) ?: return null
        return try {
            val obj = JSONObject(jsonStr)
            parsedJsonStamp = stamp
            parsedJsonRoot = obj
            obj
        } catch (e: Exception) {
            null
        }
    }

    private fun getLastUpdate(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("last_update", "--:--") ?: "--:--"

    fun buildWidgetState(context: Context): WidgetState {
        val teacherId = getTeacherId(context)
        val teacherName = getTeacherName(context)
        val updateTime = getLastUpdate(context)

        val nowCal = Calendar.getInstance()
        val nowMinuteStamp = "${nowCal.get(Calendar.YEAR)}-${nowCal.get(Calendar.DAY_OF_YEAR)}-${nowCal.get(Calendar.HOUR_OF_DAY)}:${nowCal.get(Calendar.MINUTE)}"
        val savedDay = getSelectedDay(context)
        val savedMillis = getSelectedDateMillis(context)
        val cacheKey = "$teacherId|$savedDay|$savedMillis|$updateTime|$nowMinuteStamp"

        memoryCacheState?.let { cached ->
            if (memoryCacheKey == cacheKey) return cached
        }

        val todayDow = nowCal.get(Calendar.DAY_OF_WEEK).let { if (it == Calendar.SUNDAY) 7 else it - 1 }
        val targetCal = getTargetCalendar(context)
        var targetDay = targetCal.get(Calendar.DAY_OF_WEEK).let { if (it == Calendar.SUNDAY) 1 else it - 1 }

        if (teacherId.isBlank()) {
            return WidgetState(
                teacherName = "Не настроен",
                updateTime = updateTime,
                activeDayOfWeek = targetDay,
                dayTabs = buildDayTabsForDate(targetCal),
                rows = emptyList()
            )
        }

        val root = getOrParseRootJson(context, updateTime) ?: return WidgetState(
            teacherName = teacherName,
            updateTime = updateTime,
            activeDayOfWeek = targetDay,
            dayTabs = buildDayTabsForDate(targetCal),
            rows = emptyList()
        )

        val resultState = try {
            var lessons = parseTeacherLessonsForDate(root, teacherId, targetCal, targetDay)

            if (savedDay == 0 && savedMillis == 0L && targetDay == todayDow && lessons.isNotEmpty()) {
                val nowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
                val lastLessonEnd = lessons.maxOf { it.endMin }
                if (nowMin >= lastLessonEnd + 60) {
                    if (todayDow == 6) {
                        targetDay = 1
                        targetCal.add(Calendar.DAY_OF_YEAR, 2)
                    } else {
                        targetDay = todayDow + 1
                        targetCal.add(Calendar.DAY_OF_YEAR, 1)
                    }
                    lessons = parseTeacherLessonsForDate(root, teacherId, targetCal, targetDay)
                }
            }

            val isToday = (targetCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
                    targetCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR))

            computeWeekDayState(teacherName, updateTime, targetDay, isToday, lessons, nowCal, targetCal)
        } catch (e: Exception) {
            WidgetState(
                teacherName = teacherName,
                updateTime = updateTime,
                activeDayOfWeek = targetDay,
                dayTabs = buildDayTabsForDate(targetCal),
                rows = emptyList()
            )
        }

        memoryCacheKey = cacheKey
        memoryCacheState = resultState
        return resultState
    }

    private fun parseTeacherLessonsForDate(
        root: JSONObject,
        teacherId: String,
        targetCal: Calendar,
        nikaDay: Int
    ): List<TeacherLesson> {
        val dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(targetCal.time)
        val dateDot = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(targetCal.time)

        val classesObj = root.optJSONObject("CLASSES") ?: return emptyList()
        val subjectsObj = root.optJSONObject("SUBJECTS") ?: JSONObject()
        val roomsObj = root.optJSONObject("ROOMS") ?: JSONObject()
        val groupsObj = root.optJSONObject("CLASSGROUPS") ?: JSONObject()
        val timesObj = root.optJSONObject("LESSON_TIMES") ?: JSONObject()
        val periodsObj = root.optJSONObject("PERIODS") ?: JSONObject()
        val scheduleObj = root.optJSONObject("CLASS_SCHEDULE") ?: JSONObject()
        val exchangeObj = root.optJSONObject("CLASS_EXCHANGE") ?: JSONObject()

        val validPeriodIds = mutableListOf<String>()
        val pKeys = periodsObj.keys()
        while (pKeys.hasNext()) {
            val k = pKeys.next()
            val p = periodsObj.optJSONObject(k) ?: continue
            val b = normalizeIsoDate(p.optString("b", p.optString("begin", "")))
            val e = normalizeIsoDate(p.optString("e", p.optString("end", "")))
            if (b.isNotEmpty() && e.isNotEmpty() && dateIso >= b && dateIso <= e) {
                validPeriodIds.add(k)
            }
        }
        if (validPeriodIds.isEmpty()) {
            periodsObj.keys().asSequence().firstOrNull()?.let { validPeriodIds.add(it) }
        }

        val foundLessons = mutableListOf<TeacherLesson>()

        for (periodId in validPeriodIds) {
            val periodSchedule = scheduleObj.optJSONObject(periodId) ?: continue

            val classKeys = classesObj.keys()
            while (classKeys.hasNext()) {
                val classId = classKeys.next()
                val className = classesObj.optString(classId, classId)
                val classSched = periodSchedule.optJSONObject(classId) ?: JSONObject()
                val classExch = exchangeObj.optJSONObject(classId)
                val dayExch = classExch?.optJSONObject(dateIso) ?: classExch?.optJSONObject(dateDot)
                for (lessonNum in 1..25) {
                    val dayKey = (nikaDay * 100 + lessonNum).toString()
                    val baseEntry = classSched.optJSONObject(dayKey)
                    val exchRaw = dayExch?.opt(lessonNum.toString())

                    var isCancelled = false
                    var isExchange = false
                    var activeEntry: JSONObject? = baseEntry

                    if (exchRaw != null) {
                        isExchange = true
                        if (exchRaw is String && exchRaw == "F") {
                            isCancelled = true
                        } else if (exchRaw is JSONObject) {
                            activeEntry = exchRaw
                        }
                    }

                    if (activeEntry == null) continue

                    val tArr = activeEntry.optJSONArray("t") ?: baseEntry?.optJSONArray("t") ?: continue
                    val sArr = activeEntry.optJSONArray("s") ?: baseEntry?.optJSONArray("s")
                    val rArr = activeEntry.optJSONArray("r") ?: baseEntry?.optJSONArray("r")
                    val gArr = activeEntry.optJSONArray("g") ?: baseEntry?.optJSONArray("g")

                    for (i in 0 until tArr.length()) {
                        if (tArr.optString(i) == teacherId) {
                            val subjId = sArr?.optString(i) ?: ""
                            val roomId = rArr?.optString(i) ?: ""
                            val grpId = gArr?.optString(i) ?: ""

                            val subjName = subjectsObj.optString(subjId, subjId)
                            val roomName = roomsObj.optString(roomId, roomId)
                            val grpName = if (grpId.isNotEmpty()) groupsObj.optString(grpId, "") else ""

                            val fullClass = if (grpName.isNotEmpty()) "$className ($grpName)" else className
                            val (timeStr, startMin, endMin) = parseLessonTime(timesObj, lessonNum)

                            foundLessons.add(
                                TeacherLesson(
                                    num = lessonNum,
                                    timeStr = timeStr,
                                    startMin = startMin,
                                    endMin = endMin,
                                    className = fullClass,
                                    subject = subjName,
                                    room = roomName.ifEmpty { "—" },
                                    isExchange = isExchange,
                                    isCancelled = isCancelled
                                )
                            )
                        }
                    }
                }
            }
        }

        val sorted = foundLessons
            .distinctBy { "${it.num}_${it.className}_${it.subject}_${it.isExchange}" }
            .sortedBy { it.num }

        if (sorted.isEmpty()) return emptyList()

        val withWindows = mutableListOf<TeacherLesson>()
        val firstNum = sorted.first().num
        val lastNum = sorted.last().num
        for (n in firstNum..lastNum) {
            val existing = sorted.filter { it.num == n }
            if (existing.isNotEmpty()) {
                withWindows.addAll(existing)
            } else {
                val (timeStr, startMin, endMin) = parseLessonTime(timesObj, n)
                withWindows.add(
                    TeacherLesson(
                        num = n,
                        timeStr = timeStr,
                        startMin = startMin,
                        endMin = endMin,
                        className = "Окно",
                        subject = "Свободно",
                        room = "—",
                        isWindow = true
                    )
                )
            }
        }
        return withWindows
    }

    private fun normalizeIsoDate(raw: String): String {
        val parts = raw.trim().split("-")
        if (parts.size != 3) return raw.trim()
        val y = parts[0].padStart(4, '0')
        val m = parts[1].padStart(2, '0')
        val d = parts[2].padStart(2, '0')
        return "$y-$m-$d"
    }

    private fun parseLessonTime(timesObj: JSONObject, lessonNum: Int): Triple<String, Int, Int> {
        val key = lessonNum.toString()
        val arr = timesObj.optJSONArray(key)
        var start = ""
        var end = ""
        if (arr != null && arr.length() >= 2) {
            start = arr.optString(0)
            end = arr.optString(1)
        } else {
            val str = timesObj.optString(key, "")
            val parts = str.split("-", "–")
            if (parts.size >= 2) {
                start = parts[0].trim()
                end = parts[1].trim()
            }
        }
        val startMin = toMinutes(start, 8 * 60 + (lessonNum - 1) * 55)
        val endMin = toMinutes(end, startMin + 40)
        val startFormatted = formatMinutes(startMin)
        val endFormatted = formatMinutes(endMin)
        return Triple("$startFormatted–$endFormatted", startMin, endMin)
    }

    private fun formatMinutes(totalMin: Int): String {
        val h = totalMin / 60
        val m = totalMin % 60
        return String.format(Locale.getDefault(), "%02d:%02d", h, m)
    }

    private fun toMinutes(hhmm: String, fallback: Int): Int {
        val parts = hhmm.split(":")
        if (parts.size != 2) return fallback
        val h = parts[0].trim().toIntOrNull() ?: return fallback
        val m = parts[1].trim().toIntOrNull() ?: return fallback
        return h * 60 + m
    }

    private fun computeWeekDayState(
        teacherName: String,
        updateTime: String,
        targetDay: Int,
        isToday: Boolean,
        lessons: List<TeacherLesson>,
        nowCal: Calendar,
        targetCal: Calendar
    ): WidgetState {
        if (lessons.isEmpty()) {
            return WidgetState(
                teacherName = teacherName,
                updateTime = updateTime,
                activeDayOfWeek = targetDay,
                dayTabs = buildDayTabsForDate(targetCal),
                rows = listOf(
                    LessonRowUi(
                        num = "—",
                        timeStart = "",
                        timeEnd = "",
                        classTitle = "Свободный день",
                        subject = "Уроков по расписанию нет",
                        room = "отдых",
                        breakAfterText = null,
                        isCurrent = false,
                        isAlert = false,
                        isWindow = true
                    )
                )
            )
        }

        val nowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
        val activeIdx = if (isToday) lessons.indexOfFirst { nowMin < it.endMin } else -1

        val rows = lessons.mapIndexed { idx, l ->
            val startT = l.timeStr.substringBefore("–")
            val endT = l.timeStr.substringAfter("–")
            val clsTitle = when {
                l.isCancelled -> "${l.className} • ОТМЕНА"
                l.isWindow -> "Окно"
                l.isExchange -> "${l.className} • ЗАМЕНА"
                else -> l.className
            }
            val subjText = if (l.isWindow) "Свободный урок" else l.subject
            val isCurrent = isToday && (idx == activeIdx)

            val breakText = if (idx < lessons.size - 1) {
                val nextLesson = lessons[idx + 1]
                val breakMin = nextLesson.startMin - l.endMin
                if (breakMin > 0) "перемена $breakMin мин" else null
            } else {
                null
            }

            LessonRowUi(
                num = l.num.toString(),
                timeStart = startT,
                timeEnd = endT,
                classTitle = clsTitle,
                subject = subjText,
                room = if (l.isWindow) "—" else l.room,
                breakAfterText = breakText,
                isCurrent = isCurrent,
                isAlert = l.isExchange || l.isCancelled,
                isWindow = l.isWindow
            )
        }

        return WidgetState(
            teacherName = teacherName,
            updateTime = updateTime,
            activeDayOfWeek = targetDay,
            dayTabs = buildDayTabsForDate(targetCal),
            rows = rows
        )
    }
}

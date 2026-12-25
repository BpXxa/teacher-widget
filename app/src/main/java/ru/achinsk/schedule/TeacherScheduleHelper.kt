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
    val isCancelled: Boolean = false,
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
    private const val DEFAULT_SCHOOL_URL = "https://raspisanie.nikasoft.ru/95807346.html"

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
        val cleanUrl = schoolUrl.trim().ifBlank { DEFAULT_SCHOOL_URL }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("school_url", cleanUrl)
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
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("school_url", DEFAULT_SCHOOL_URL)
            ?.trim()
            ?: ""
        // Защита от обрезанных ссылок вида https://nikasoft.ru без .html
        return if (saved.endsWith(".html", ignoreCase = true) || saved.endsWith(".js", ignoreCase = true)) {
            saved
        } else {
            DEFAULT_SCHOOL_URL
        }
    }
    fun fetchAndCacheJson(context: Context): String? {
        var urlStr = getSchoolUrl(context)
        if (urlStr.startsWith("http://", ignoreCase = true)) {
            urlStr = "https://" + urlStr.substring(7)
        }

        return try {
            val initialText = downloadText(urlStr)
            if (initialText.isBlank()) return getCachedJson(context)

            val urlsToTry = mutableListOf<String>()

            if (!urlStr.endsWith(".html", ignoreCase = true) && !initialText.trimStart().startsWith("<")) {
                urlsToTry.add(urlStr)
            } else {
                val baseUri = URL(urlStr)
                val scriptRegex = Regex("""<script[^>]+src=["']([^"']+\.js[^"']*)["']""", RegexOption.IGNORE_CASE)
                val rawScripts = scriptRegex.findAll(initialText)
                    .map { it.groupValues[1] }
                    .filterNot { it.contains("schedule.js", true) || it.contains("tag_", true) }
                    .toList()

                // Файл данных НИКА-Софт всегда содержит ID школы и штамп времени (например 95807346_20261224170829.js)
                val sortedScripts = rawScripts.sortedByDescending { src ->
                    when {
                        Regex("""\d{6,}""").containsMatchIn(src) -> 3
                        src.contains("data", true) -> 2
                        else -> 1
                    }
                }

                for (src in sortedScripts) {
                    val resolved = URL(baseUri, src).toString().replace("http://", "https://")
                    if (resolved !in urlsToTry) urlsToTry.add(resolved)
                }
            }

            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastLoadedScriptUrl = prefs.getString("last_js_url", "") ?: ""

            for (candidateUrl in urlsToTry) {
                // Если имя JS-файла с таймстемпом не изменилось и кэш уже есть — не качаем заново
                if (candidateUrl == lastLoadedScriptUrl && candidateUrl != urlStr) {
                    val existing = getCachedJson(context)
                    if (!existing.isNullOrBlank()) {
                        val nowTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Calendar.getInstance().time)
                        prefs.edit().putString("last_update", nowTime).apply()
                        return existing
                    }
                }

                val jsText = if (candidateUrl == urlStr) initialText else downloadText(candidateUrl)
                val cleanJson = extractScheduleJson(jsText)
                if (cleanJson != null) {
                    val nowTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Calendar.getInstance().time)
                    invalidateJsonCache()
                    prefs.edit()
                        .putString("cached_json", cleanJson)
                        .putString("last_js_url", candidateUrl)
                        .putString("last_update", nowTime)
                        .apply()
                    return cleanJson
                }
            }

            getCachedJson(context)
        } catch (e: Exception) {
            getCachedJson(context)
        }
    }

    private fun extractScheduleJson(text: String): String? {
        if (text.isBlank()) return null
        val varAssignRegex = Regex("""(?:var|let|const|window\.)?\s*NIKA\s*=\s*\{""")
        val match = varAssignRegex.find(text)
        val startIdx = if (match != null) text.indexOf('{', match.range.first) else text.indexOf('{')
        val endIdx = text.lastIndexOf('}')

        if (startIdx == -1 || endIdx <= startIdx) return null

        return try {
            val candidate = text.substring(startIdx, endIdx + 1)
            val obj = JSONObject(candidate)
            val hasTeachers = (obj.optJSONObject("TEACHERS")?.length() ?: 0) > 0
            val hasSchedule = obj.has("TEACH_SCHEDULE") || obj.has("CLASS_SCHEDULE")
            if (hasTeachers && hasSchedule) candidate else null
        } catch (_: Exception) {
            null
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
            var lessons = parseTeacherLessonsExact(root, teacherId, targetCal, targetDay)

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
                    lessons = parseTeacherLessonsExact(root, teacherId, targetCal, targetDay)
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
    /**
     * Алгоритм 1-в-1 повторяет отрисовку вкладки teachsched из официального schedule.js НИКА-Софт:
     * 1. Проверяет HOLIDAYS (каникулы / переносы дней).
     * 2. Читает NIKA.TEACH_EXCHANGE[teacherId][dd.MM.yyyy][lessonNum].
     * 3. Если s == "F" — берёт базовый урок из TEACH_SCHEDULE и помечает isCancelled = true (красный зачёркнутый).
     * 4. Если замена на другой предмет/класс — берёт данные из TEACH_EXCHANGE и помечает isExchange = true.
     */
    private fun parseTeacherLessonsExact(
        root: JSONObject,
        teacherId: String,
        targetCal: Calendar,
        rawDayOfWeek: Int
    ): List<TeacherLesson> {
        val dateRu = SimpleDateFormat("dd.MM.yyyy", Locale.US).format(targetCal.time)
        val dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(targetCal.time)

        val subjectsObj = root.optJSONObject("SUBJECTS") ?: JSONObject()
        val roomsObj = root.optJSONObject("ROOMS") ?: JSONObject()
        val groupsObj = root.optJSONObject("CLASSGROUPS") ?: JSONObject()
        val classesObj = root.optJSONObject("CLASSES") ?: JSONObject()
        val periodsObj = root.optJSONObject("PERIODS") ?: JSONObject()
        val holidaysObj = root.optJSONObject("HOLIDAYS") ?: JSONObject()

        var effectiveDay = rawDayOfWeek
        var forcedPeriodId: String? = null
        var forcedWeekNum = 0

        // Проверка каникул и переносов рабочих дней (как в schedule.js)
        val holiday = holidaysObj.optJSONObject(dateRu) ?: holidaysObj.optJSONObject(dateIso)
        if (holiday != null) {
            val type = holiday.optString("type", "")
            if (type == "vacation") return emptyList()
            if (type == "transfer") {
                effectiveDay = holiday.optInt("daynum", effectiveDay)
                forcedWeekNum = holiday.optInt("weeknum", 0)
                forcedPeriodId = holiday.optString("period", "").ifEmpty { null }
            }
        }

        // Определяем период (в JSON даты периодов в формате dd.MM.yyyy)
        var activePeriodId = forcedPeriodId
        if (activePeriodId == null) {
            val targetMs = normalizeDayMillis(targetCal)
            val pKeys = periodsObj.keys()
            while (pKeys.hasNext()) {
                val k = pKeys.next()
                val p = periodsObj.optJSONObject(k) ?: continue
                val bMs = parseNikaDateMillis(p.optString("b", ""))
                val eMs = parseNikaDateMillis(p.optString("e", ""))
                if (bMs != null && eMs != null && targetMs in bMs..eMs) {
                    activePeriodId = k
                    break
                }
            }
        }
        if (activePeriodId == null) {
            activePeriodId = periodsObj.keys().asSequence().firstOrNull() ?: return emptyList()
        }

        val firstLesson = root.optInt("FIRSTLESSONNUM", 1)
        val maxLessons = root.optInt("LESSONSINDAY", 13).coerceAtLeast(13)
        val useRooms = root.optBoolean("USEROOMS", true)

        val teachSchedRoot = root.optJSONObject("TEACH_SCHEDULE")
        val teachExchRoot = root.optJSONObject("TEACH_EXCHANGE")

        val foundLessons = mutableListOf<TeacherLesson>()

        if (teachSchedRoot != null) {
            val periodTeachSched = teachSchedRoot.optJSONObject(activePeriodId)?.optJSONObject(teacherId) ?: JSONObject()
            val dayTeachExch = teachExchRoot?.optJSONObject(teacherId)?.optJSONObject(dateRu)
                ?: teachExchRoot?.optJSONObject(teacherId)?.optJSONObject(dateIso)

            for (lessonNum in firstLesson..maxLessons) {
                val baseKey = effectiveDay.toString() + lessonNum.toString().padStart(2, '0')
                val exchEntry = dayTeachExch?.optJSONObject(lessonNum.toString())

                var hasExchange = (exchEntry != null)
                var isCancelled = false
                var activeData: JSONObject? = null

                if (exchEntry != null) {
                    val exchSubj = exchEntry.optString("s", "")
                    if (exchSubj == "F") {
                        isCancelled = true
                    } else {
                        activeData = exchEntry
                    }
                }

                // Если замены нет ИЛИ урок отменён ("F") — берём данные урока из TEACH_SCHEDULE (точно как в schedule.js!)
                if (!hasExchange || isCancelled) {
                    activeData = periodTeachSched.optJSONObject(baseKey)
                        ?: (if (forcedWeekNum > 0) periodTeachSched.optJSONObject("$forcedWeekNum$baseKey") else null)
                        ?: periodTeachSched.optJSONObject("1$baseKey")
                        ?: periodTeachSched.optJSONObject("2$baseKey")
                }

                if (activeData == null) continue

                val subjId = activeData.optString("s", "")
                if (subjId.isEmpty() || subjId == "M") continue // M — методический час, на сайте не выводится как урок

                val subjName = subjectsObj.optString(subjId, subjId)
                val classTitle = buildTeachClassAndGroupTitle(activeData, classesObj, groupsObj)
                val roomId = activeData.optString("r", "")
                val roomName = if (useRooms && roomId.isNotEmpty()) roomsObj.optString(roomId, roomId) else "—"
                val (timeStr, startMin, endMin) = parseLessonTime(root, lessonNum, effectiveDay)

                foundLessons.add(
                    TeacherLesson(
                        num = lessonNum,
                        timeStr = timeStr,
                        startMin = startMin,
                        endMin = endMin,
                        className = classTitle.ifEmpty { "Класс" },
                        subject = subjName,
                        room = roomName.ifEmpty { "—" },
                        isExchange = hasExchange,
                        isCancelled = isCancelled
                    )
                )
            }
        } else {
            // Резервный вариант через CLASS_SCHEDULE (если школа отключила TEACH_SCHEDULE в настройках экспорта)
            parseFromClassScheduleFallback(
                root, activePeriodId, teacherId, dateRu, dateIso, effectiveDay,
                firstLesson, maxLessons, useRooms, classesObj, subjectsObj, roomsObj, groupsObj, foundLessons
            )
        }

        if (foundLessons.isEmpty()) return emptyList()

        // Заполнение окон между первым и последним уроком
        val withWindows = mutableListOf<TeacherLesson>()
        val minNum = foundLessons.minOf { it.num }
        val maxNum = foundLessons.maxOf { it.num }
        for (n in minNum..maxNum) {
            val existing = foundLessons.filter { it.num == n }
            if (existing.isNotEmpty()) {
                withWindows.addAll(existing)
            } else {
                val (timeStr, startMin, endMin) = parseLessonTime(root, n, effectiveDay)
                withWindows.add(
                    TeacherLesson(n, timeStr, startMin, endMin, "Окно", "Свободно", "—", isWindow = true)
                )
            }
        }
        return withWindows
    }

    private fun buildTeachClassAndGroupTitle(
        entry: JSONObject,
        classesObj: JSONObject,
        groupsObj: JSONObject
    ): String {
        val cArr = entry.optJSONArray("c")
        val classNames = mutableListOf<String>()
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val cId = cArr.optString(i, "")
                if (cId.isNotEmpty()) {
                    val name = classesObj.optString(cId, cId)
                    if (name !in classNames) classNames.add(name)
                }
            }
        } else {
            val singleC = entry.optString("c", "")
            if (singleC.isNotEmpty()) classNames.add(classesObj.optString(singleC, singleC))
        }
        val clsStr = classNames.joinToString(", ")
        val gArr = entry.optJSONArray("g")
        val groupNames = mutableListOf<String>()
        if (gArr != null) {
            for (i in 0 until gArr.length()) {
                val gId = gArr.optString(i, "")
                if (gId.isNotEmpty() && gId != "-1") {
                    val gName = groupsObj.optString(gId, "")
                    if (gName.isNotEmpty() && gName !in groupNames) groupNames.add(gName)
                }
            }
        }
        val grpStr = groupNames.joinToString(", ")
            .replace("группа", "гр.", ignoreCase = true)
        return if (grpStr.isNotEmpty()) "$clsStr ($grpStr)" else clsStr
    }

    private fun parseFromClassScheduleFallback(
        root: JSONObject,
        periodId: String,
        teacherId: String,
        dateRu: String,
        dateIso: String,
        effectiveDay: Int,
        firstLesson: Int,
        maxLessons: Int,
        useRooms: Boolean,
        classesObj: JSONObject,
        subjectsObj: JSONObject,
        roomsObj: JSONObject,
        groupsObj: JSONObject,
        outLessons: MutableList<TeacherLesson>
    ) {
        val periodSched = root.optJSONObject("CLASS_SCHEDULE")?.optJSONObject(periodId) ?: return
        val classExchRoot = root.optJSONObject("CLASS_EXCHANGE") ?: JSONObject()
        val classKeys = classesObj.keys()

        while (classKeys.hasNext()) {
            val classId = classKeys.next()
            val className = classesObj.optString(classId, classId)
            val classSched = periodSched.optJSONObject(classId) ?: continue
            val dayExch = classExchRoot.optJSONObject(classId)?.optJSONObject(dateRu)
                ?: classExchRoot.optJSONObject(classId)?.optJSONObject(dateIso)

            for (lessonNum in firstLesson..maxLessons) {
                val baseKey = effectiveDay.toString() + lessonNum.toString().padStart(2, '0')
                val baseEntry = classSched.optJSONObject(baseKey)
                val exchEntry = dayExch?.optJSONObject(lessonNum.toString())
                if (baseEntry == null && exchEntry == null) continue

                val isFullCancel = exchEntry?.optJSONArray("s")?.optString(0) == "F"
                val activeEntry = if (exchEntry != null && !isFullCancel) exchEntry else baseEntry ?: continue

                val tArr = activeEntry.optJSONArray("t") ?: continue
                val sArr = activeEntry.optJSONArray("s")
                val rArr = activeEntry.optJSONArray("r")
                val gArr = activeEntry.optJSONArray("g")

                for (i in 0 until tArr.length()) {
                    if (tArr.optString(i) != teacherId) continue
                    val subjId = sArr?.optString(i, "") ?: ""
                    val isSubjCancel = isFullCancel || subjId == "F" || subjId.isEmpty()
                    val baseSubjId = baseEntry?.optJSONArray("s")?.optString(i, "") ?: subjId
                    val subjName = subjectsObj.optString(if (isSubjCancel) baseSubjId else subjId, baseSubjId)
                    val roomId = rArr?.optString(i, "") ?: ""
                    val roomName = if (useRooms && roomId.isNotEmpty()) roomsObj.optString(roomId, roomId) else "—"
                    val grpId = gArr?.optString(i, "") ?: ""
                    val grpName = if (grpId.isNotEmpty()) groupsObj.optString(grpId, "") else ""
                    val fullClass = if (grpName.isNotEmpty()) "$className ($grpName)" else className
                    val (timeStr, startMin, endMin) = parseLessonTime(root, lessonNum, effectiveDay)

                    outLessons.add(
                        TeacherLesson(
                            num = lessonNum,
                            timeStr = timeStr,
                            startMin = startMin,
                            endMin = endMin,
                            className = fullClass,
                            subject = subjName,
                            room = roomName.ifEmpty { "—" },
                            isExchange = (exchEntry != null),
                            isCancelled = isSubjCancel
                        )
                    )
                }
            }
        }
    }

    private fun parseNikaDateMillis(raw: String): Long? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        val fmt = if (clean.contains(".")) {
            SimpleDateFormat("dd.MM.yyyy", Locale.US)
        } else {
            SimpleDateFormat("yyyy-MM-dd", Locale.US)
        }
        return try {
            val d = fmt.parse(clean) ?: return null
            val c = Calendar.getInstance().apply { time = d }
            normalizeDayMillis(c)
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeDayMillis(cal: Calendar): Long {
        return (cal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun parseLessonTime(root: JSONObject, lessonNum: Int, nikaDay: Int): Triple<String, Int, Int> {
        val byDayObj = root.optJSONObject("LESSON_TIMES_BY_DAY")?.optJSONObject(nikaDay.toString())
        val timesObj = root.optJSONObject("LESSON_TIMES") ?: JSONObject()
        val key = lessonNum.toString()

        val arr = byDayObj?.optJSONArray(key) ?: timesObj.optJSONArray(key)
        var start = ""
        var end = ""
        if (arr != null && arr.length() >= 2) {
            start = arr.optString(0)
            end = arr.optString(1)
        }
        val startMin = toMinutes(start, 8 * 60 + (lessonNum - 1) * 55)
        val endMin = toMinutes(end, startMin + 40)
        return Triple("${formatMinutes(startMin)}–${formatMinutes(endMin)}", startMin, endMin)
    }

    private fun formatMinutes(totalMin: Int): String =
        String.format(Locale.getDefault(), "%02d:%02d", totalMin / 60, totalMin % 60)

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
                        isCancelled = false,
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
            val clsTitle = if (l.isWindow) "Окно" else l.className
            val subjText = when {
                l.isWindow -> "Свободный урок"
                l.isCancelled -> "ОТМЕНА • ${l.subject}"
                l.isExchange -> "ЗАМЕНА • ${l.subject}"
                else -> l.subject
            }
            val roomText = when {
                l.isWindow -> "—"
                l.isCancelled -> "ОТМЕНА"
                else -> l.room
            }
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
                room = roomText,
                breakAfterText = breakText,
                isCurrent = isCurrent,
                isAlert = l.isExchange || l.isCancelled,
                isCancelled = l.isCancelled,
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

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
        val defaultUrl = "https://nikasoft.ru"
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("school_url", defaultUrl)
            ?.ifBlank { defaultUrl }
            ?: defaultUrl
    }
    fun fetchAndCacheJson(context: Context): String? {
        var urlStr = getSchoolUrl(context).trim()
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
                    .filterNot {
                        it.contains("yandex", true) ||
                        it.contains("google", true) ||
                        it.contains("jquery", true) ||
                        it.contains("bootstrap", true)
                    }
                    .toList()

                val sortedScripts = rawScripts.sortedByDescending { src ->
                    when {
                        Regex("""\d{5,}""").containsMatchIn(src) -> 3
                        src.contains("data", true) || src.contains("rasp", true) -> 2
                        src.contains("nika", true) -> 1
                        else -> 0
                    }
                }

                for (src in sortedScripts) {
                    val resolved = URL(baseUri, src).toString().replace("http://", "https://")
                    if (resolved !in urlsToTry) urlsToTry.add(resolved)
                }
            }

            for (candidateUrl in urlsToTry) {
                val jsText = if (candidateUrl == urlStr) initialText else downloadText(candidateUrl)
                val cleanJson = extractScheduleJson(jsText)
                if (cleanJson != null) {
                    val nowTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Calendar.getInstance().time)
                    invalidateJsonCache()
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                        .putString("cached_json", cleanJson)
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
        val varAssignRegex = Regex("""(?:var|let|const|window\.)?\s*[A-Za-z0-9_$]+\s*=\s*\{""")
        val match = varAssignRegex.find(text)
        val startIdx = if (match != null) {
            text.indexOf('{', match.range.first)
        } else {
            text.indexOf('{')
        }
        val endIdx = text.lastIndexOf('}')

        if (startIdx == -1 || endIdx <= startIdx) return null

        return try {
            val candidate = text.substring(startIdx, endIdx + 1)
            val obj = JSONObject(candidate)
            val hasTeachers = obj.has("TEACHERS") && (obj.optJSONObject("TEACHERS")?.length() ?: 0) > 0
            val hasSchedule = obj.has("CLASS_SCHEDULE") || obj.has("TEACHER_SCHEDULE") || obj.has("TCH_SCHEDULE")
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
        val dateFormats = listOf(
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(targetCal.time),
            SimpleDateFormat("dd.MM.yyyy", Locale.US).format(targetCal.time),
            SimpleDateFormat("dd.MM.yy", Locale.US).format(targetCal.time),
            SimpleDateFormat("yyyyMMdd", Locale.US).format(targetCal.time)
        )

        val subjectsObj = root.optJSONObject("SUBJECTS") ?: JSONObject()
        val roomsObj = root.optJSONObject("ROOMS") ?: JSONObject()
        val groupsObj = root.optJSONObject("CLASSGROUPS") ?: JSONObject()
        val classesObj = root.optJSONObject("CLASSES") ?: JSONObject()
        val timesObj = root.optJSONObject("LESSON_TIMES") ?: JSONObject()
        val periodsObj = root.optJSONObject("PERIODS") ?: JSONObject()

        val dateIso = dateFormats[0]
        val validPeriodIds = mutableListOf<String>()
        val pKeys = periodsObj.keys()
        while (pKeys.hasNext()) {
            val k = pKeys.next()
            val p = periodsObj.optJSONObject(k) ?: continue
            val b = normalizeIsoDate(p.optString("b", p.optString("begin", "")))
            val e = normalizeIsoDate(p.optString("e", p.optString("end", "")))
            if (b.isNotEmpty() && e.isNotEmpty() && dateIso in b..e) {
                validPeriodIds.add(k)
            }
        }
        if (validPeriodIds.isEmpty()) {
            periodsObj.keys().asSequence().lastOrNull()?.let { validPeriodIds.add(it) }
        }

        val foundLessons = mutableListOf<TeacherLesson>()

        val tchSchedRoot = root.optJSONObject("TEACHER_SCHEDULE") ?: root.optJSONObject("TCH_SCHEDULE")
        val tchExchRoot = root.optJSONObject("TEACHER_EXCHANGE") ?: root.optJSONObject("TCH_EXCHANGE")

        if (tchSchedRoot != null) {
            val teacherExchByDate = findDateBlock(tchExchRoot?.optJSONObject(teacherId), dateFormats)
            for (periodId in validPeriodIds) {
                val tchPeriod = tchSchedRoot.optJSONObject(periodId)?.optJSONObject(teacherId) ?: continue
                for (lessonNum in 1..25) {
                    val dayKey = (nikaDay * 100 + lessonNum).toString()
                    val baseEntry = tchPeriod.optJSONObject(dayKey)
                    val exchRaw = findLessonInExch(teacherExchByDate, lessonNum, dayKey)
                    if (baseEntry == null && exchRaw == null) continue

                    foundLessons.addAll(
                        resolveEntryPair(
                            lessonNum, nikaDay, baseEntry, exchRaw, null, null,
                            classesObj, subjectsObj, roomsObj, groupsObj, timesObj
                        )
                    )
                }
            }
        }

        if (foundLessons.isEmpty()) {
            val classSchedRoot = root.optJSONObject("CLASS_SCHEDULE") ?: JSONObject()
            val classExchRoot = root.optJSONObject("CLASS_EXCHANGE") ?: JSONObject()

            for (periodId in validPeriodIds) {
                val periodSchedule = classSchedRoot.optJSONObject(periodId) ?: continue
                val classKeys = classesObj.keys()
                while (classKeys.hasNext()) {
                    val classId = classKeys.next()
                    val className = classesObj.optString(classId, classId)
                    val classSched = periodSchedule.optJSONObject(classId) ?: JSONObject()
                    val dayExch = findDateBlock(classExchRoot.optJSONObject(classId), dateFormats)

                    for (lessonNum in 1..25) {
                        val dayKey = (nikaDay * 100 + lessonNum).toString()
                        val baseEntry = classSched.optJSONObject(dayKey)
                        val exchRaw = findLessonInExch(dayExch, lessonNum, dayKey)
                        if (baseEntry == null && exchRaw == null) continue

                        foundLessons.addAll(
                            resolveEntryPair(
                                lessonNum, nikaDay, baseEntry, exchRaw, teacherId, className,
                                classesObj, subjectsObj, roomsObj, groupsObj, timesObj
                            )
                        )
                    }
                }
            }
        }

        val sorted = foundLessons
            .distinctBy { "${it.num}|${it.className}|${it.subject}|${it.isCancelled}|${it.isExchange}" }
            .sortedWith(compareBy({ it.num }, { it.isCancelled }))

        if (sorted.isEmpty()) return emptyList()

        val withWindows = mutableListOf<TeacherLesson>()
        for (n in sorted.first().num..sorted.last().num) {
            val existing = sorted.filter { it.num == n }
            if (existing.isNotEmpty()) {
                withWindows.addAll(existing)
            } else {
                val (timeStr, startMin, endMin) = parseLessonTime(timesObj, n, nikaDay)
                withWindows.add(
                    TeacherLesson(n, timeStr, startMin, endMin, "Окно", "Свободно", "—", isWindow = true)
                )
            }
        }
        return withWindows
    }

    private fun resolveEntryPair(
        lessonNum: Int,
        nikaDay: Int,
        baseEntry: JSONObject?,
        exchRaw: Any?,
        teacherId: String?,
        fallbackClassName: String?,
        classesObj: JSONObject,
        subjectsObj: JSONObject,
        roomsObj: JSONObject,
        groupsObj: JSONObject,
        timesObj: JSONObject
    ): List<TeacherLesson> {
        val result = mutableListOf<TeacherLesson>()
        val (timeStr, startMin, endMin) = parseLessonTime(timesObj, lessonNum, nikaDay)
        val baseSlots = extractSlots(baseEntry, null, teacherId, fallbackClassName, classesObj, subjectsObj, roomsObj, groupsObj)

        if (exchRaw == null) {
            return baseSlots.map {
                TeacherLesson(lessonNum, timeStr, startMin, endMin, it.fullClass, it.subject, it.room)
            }
        }

        val isFullCancel = when (exchRaw) {
            JSONObject.NULL -> true
            is String -> exchRaw.equals("F", true) || exchRaw.equals("X", true) || exchRaw.isBlank()
            is JSONObject -> {
                val f = exchRaw.optString("f", "")
                f.equals("F", true) || f == "1" || exchRaw.optBoolean("cancel", false) || exchRaw.optInt("cancel", 0) == 1
            }
            else -> false
        }

        if (isFullCancel) {
            return baseSlots.map {
                TeacherLesson(lessonNum, timeStr, startMin, endMin, it.fullClass, it.subject, it.room, isExchange = true, isCancelled = true)
            }
        }

        if (exchRaw is JSONObject) {
            val exchSlots = extractSlots(exchRaw, baseEntry, teacherId, fallbackClassName, classesObj, subjectsObj, roomsObj, groupsObj)

            for (bSlot in baseSlots) {
                val stillPresent = exchSlots.any {
                    it.fullClass == bSlot.fullClass && it.subject == bSlot.subject && !it.isSlotCancelled
                }
                if (!stillPresent) {
                    result.add(
                        TeacherLesson(lessonNum, timeStr, startMin, endMin, bSlot.fullClass, bSlot.subject, bSlot.room, isExchange = true, isCancelled = true)
                    )
                }
            }

            for (eSlot in exchSlots) {
                val isSameAsBase = baseSlots.any {
                    it.fullClass == eSlot.fullClass && it.subject == eSlot.subject && it.room == eSlot.room
                }
                result.add(
                    TeacherLesson(
                        num = lessonNum,
                        timeStr = timeStr,
                        startMin = startMin,
                        endMin = endMin,
                        className = eSlot.fullClass,
                        subject = eSlot.subject,
                        room = eSlot.room,
                        isExchange = !isSameAsBase || eSlot.isSlotCancelled,
                        isCancelled = eSlot.isSlotCancelled
                    )
                )
            }
        }

        return result
    }
    private data class RawSlot(
        val fullClass: String,
        val subject: String,
        val room: String,
        val isSlotCancelled: Boolean
    )

    private fun extractSlots(
        entry: JSONObject?,
        fallbackEntry: JSONObject?,
        filterTeacherId: String?,
        fallbackClassName: String?,
        classesObj: JSONObject,
        subjectsObj: JSONObject,
        roomsObj: JSONObject,
        groupsObj: JSONObject
    ): List<RawSlot> {
        if (entry == null) return emptyList()
        val tArr = entry.optJSONArray("t") ?: fallbackEntry?.optJSONArray("t")
        val cArr = entry.optJSONArray("c") ?: fallbackEntry?.optJSONArray("c")
        val sArr = entry.optJSONArray("s") ?: fallbackEntry?.optJSONArray("s")
        val rArr = entry.optJSONArray("r") ?: fallbackEntry?.optJSONArray("r")
        val gArr = entry.optJSONArray("g") ?: fallbackEntry?.optJSONArray("g")
        val fArr = entry.optJSONArray("f")

        val count = listOfNotNull(tArr?.length(), cArr?.length(), sArr?.length()).maxOrNull() ?: 0
        val slots = mutableListOf<RawSlot>()

        for (i in 0 until count) {
            val tId = tArr?.optString(i, "") ?: ""
            if (filterTeacherId != null && tId != filterTeacherId) continue

            val subjId = sArr?.optString(i, "") ?: ""
            val roomId = rArr?.optString(i, "") ?: ""
            val grpId = gArr?.optString(i, "") ?: ""
            val clsId = cArr?.optString(i, "") ?: ""
            val flagVal = fArr?.optString(i, "") ?: ""

            val isCancelled = subjId.equals("F", true) || tId.equals("F", true) || flagVal.equals("F", true)

            val clsName = if (clsId.isNotEmpty()) classesObj.optString(clsId, clsId) else (fallbackClassName ?: "")
            val grpName = if (grpId.isNotEmpty()) groupsObj.optString(grpId, "") else ""
            val fullClass = if (grpName.isNotEmpty()) "$clsName ($grpName)" else clsName
            val subjName = if (isCancelled && subjId.equals("F", true)) "Урок отменён" else subjectsObj.optString(subjId, subjId)
            val roomName = roomsObj.optString(roomId, roomId).ifEmpty { "—" }

            slots.add(RawSlot(fullClass, subjName, roomName, isCancelled))
        }
        return slots
    }

    private fun findDateBlock(container: JSONObject?, dateFormats: List<String>): JSONObject? {
        if (container == null) return null
        for (fmt in dateFormats) {
            container.optJSONObject(fmt)?.let { return it }
        }
        return null
    }

    private fun findLessonInExch(dayExch: JSONObject?, lessonNum: Int, dayKey: String): Any? {
        if (dayExch == null) return null
        return dayExch.opt(lessonNum.toString()) ?: dayExch.opt(dayKey)
    }

    private fun normalizeIsoDate(raw: String): String {
        val parts = raw.trim().split("-")
        if (parts.size != 3) return raw.trim()
        val y = parts[0].padStart(4, '0')
        val m = parts[1].padStart(2, '0')
        val d = parts[2].padStart(2, '0')
        return "$y-$m-$d"
    }

    private fun parseLessonTime(timesObj: JSONObject, lessonNum: Int, nikaDay: Int = 0): Triple<String, Int, Int> {
        val dayLessonKey = if (nikaDay > 0) (nikaDay * 100 + lessonNum).toString() else ""
        val key = if (dayLessonKey.isNotEmpty() && timesObj.has(dayLessonKey)) dayLessonKey else lessonNum.toString()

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

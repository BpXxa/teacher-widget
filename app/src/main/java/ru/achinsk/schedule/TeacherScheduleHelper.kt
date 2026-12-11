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

data class WidgetState(
    val teacherName: String,
    val updateTime: String,
    val statusBadge: String,
    val statusColor: Int,
    val mainTitle: String,
    val mainRoom: String,
    val mainSubtitle: String,
    val nextLines: List<Pair<String, Boolean>>
)

object TeacherScheduleHelper {

    private const val PREFS_NAME = "teacher_widget_prefs"

    fun saveSettings(context: Context, schoolUrl: String, teacherId: String, teacherName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("school_url", schoolUrl)
            .putString("teacher_id", teacherId)
            .putString("teacher_name", teacherName)
            .apply()
    }

    fun getTeacherId(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("teacher_id", "") ?: ""

    fun getTeacherName(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("teacher_name", "Выберите учителя") ?: "Выберите учителя"

    fun getSchoolUrl(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("school_url", "") ?: ""

        fun fetchAndCacheJson(context: Context): String? {
        val urlStr = getSchoolUrl(context)
        if (urlStr.isBlank()) return getCachedJson(context)

        return try {
            var targetUrl = urlStr
            var text = downloadText(targetUrl)

            // Если передана .html страница, ищем внутри неё ссылку на .js файл с данными
            if (targetUrl.endsWith(".html", ignoreCase = true) || text.trimStart().startsWith("<")) {
                val regex = Regex("""src=["']([^"']*95807346[^"']*\.js[^"']*|[^"']*nika_data[^"']*\.js[^"']*)["']""", RegexOption.IGNORE_CASE)
                val match = regex.find(text)
                if (match != null) {
                    val src = match.groupValues[1]
                    targetUrl = when {
                        src.startsWith("http") -> src
                        src.startsWith("/") -> "https://raspisanie.nikasoft.ru$src"
                        else -> targetUrl.substringBeforeLast('/') + "/" + src
                    }
                    text = downloadText(targetUrl)
                }
            }

            val startIdx = text.indexOf('{')
            val endIdx = text.lastIndexOf('}')
            if (startIdx != -1 && endIdx > startIdx) {
                val cleanJson = text.substring(startIdx, endIdx + 1)
                val nowTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Calendar.getInstance().time)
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

    private fun downloadText(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        val res = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        return res
    }


    private fun getCachedJson(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("cached_json", null)

    private fun getLastUpdate(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("last_update", "--:--") ?: "--:--"

    fun buildWidgetState(context: Context): WidgetState {
        val teacherId = getTeacherId(context)
        val teacherName = getTeacherName(context)
        val updateTime = getLastUpdate(context)

        if (teacherId.isBlank()) {
            return WidgetState(
                teacherName = "Не настроен",
                updateTime = updateTime,
                statusBadge = "НАСТРОЙКА",
                statusColor = 0xFF63B3ED.toInt(),
                mainTitle = "Выберите учителя",
                mainRoom = "каб. —",
                mainSubtitle = "Нажмите на виджет, чтобы открыть список",
                nextLines = emptyList()
            )
        }

        val jsonStr = getCachedJson(context) ?: return WidgetState(
            teacherName = teacherName,
            updateTime = updateTime,
            statusBadge = "НЕТ ДАННЫХ",
            statusColor = 0xFFFC8181.toInt(),
            mainTitle = "Нет расписания",
            mainRoom = "каб. —",
            mainSubtitle = "Нажмите ↻ или проверьте интернет",
            nextLines = emptyList()
        )

        return try {
            val root = JSONObject(jsonStr)
            val cal = Calendar.getInstance()
            val lessons = parseTeacherLessonsForDate(root, teacherId, cal)
            computeCurrentState(teacherName, updateTime, lessons, cal)
        } catch (e: Exception) {
            WidgetState(
                teacherName = teacherName,
                updateTime = updateTime,
                statusBadge = "ОШИБКА",
                statusColor = 0xFFFC8181.toInt(),
                mainTitle = "Ошибка чтения данных",
                mainRoom = "каб. —",
                mainSubtitle = e.message ?: "Попробуйте обновить",
                nextLines = emptyList()
            )
        }
    }

    private fun parseTeacherLessonsForDate(root: JSONObject, teacherId: String, cal: Calendar): List<TeacherLesson> {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val nikaDay = if (dow == Calendar.SUNDAY) 7 else dow - 1
        if (nikaDay !in 1..6) return emptyList()

        val dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(cal.time)
        val dateDot = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(cal.time)

        val classesObj = root.optJSONObject("CLASSES") ?: return emptyList()
        val subjectsObj = root.optJSONObject("SUBJECTS") ?: JSONObject()
        val roomsObj = root.optJSONObject("ROOMS") ?: JSONObject()
        val groupsObj = root.optJSONObject("CLASSGROUPS") ?: JSONObject()
        val timesObj = root.optJSONObject("LESSON_TIMES") ?: JSONObject()
        val periodsObj = root.optJSONObject("PERIODS") ?: JSONObject()
        val scheduleObj = root.optJSONObject("CLASS_SCHEDULE") ?: JSONObject()
        val exchangeObj = root.optJSONObject("CLASS_EXCHANGE") ?: JSONObject()

        var periodId = periodsObj.keys().asSequence().firstOrNull() ?: ""
        val pKeys = periodsObj.keys()
        while (pKeys.hasNext()) {
            val k = pKeys.next()
            val p = periodsObj.optJSONObject(k) ?: continue
            val b = p.optString("b", p.optString("begin", ""))
            val e = p.optString("e", p.optString("end", ""))
            if (b.isNotEmpty() && e.isNotEmpty() && dateIso >= b && dateIso <= e) {
                periodId = k
                break
            }
        }

        val periodSchedule = scheduleObj.optJSONObject(periodId) ?: JSONObject()
        val foundLessons = mutableListOf<TeacherLesson>()

        val classKeys = classesObj.keys()
        while (classKeys.hasNext()) {
            val classId = classKeys.next()
            val className = classesObj.optString(classId, classId)
            val classSched = periodSchedule.optJSONObject(classId) ?: JSONObject()
            val classExch = exchangeObj.optJSONObject(classId)
            val dayExch = classExch?.optJSONObject(dateIso) ?: classExch?.optJSONObject(dateDot)

            for (lessonNum in 1..10) {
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

                val tArr = activeEntry.optJSONArray("t") ?: continue
                val sArr = activeEntry.optJSONArray("s")
                val rArr = activeEntry.optJSONArray("r")
                val gArr = activeEntry.optJSONArray("g")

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

        val sorted = foundLessons.sortedBy { it.num }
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
                        subject = "Свободный урок",
                        room = "—",
                        isWindow = true
                    )
                )
            }
        }
        return withWindows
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
        val label = if (start.isNotEmpty() && end.isNotEmpty()) "$start–$end" else "$lessonNum урок"
        return Triple(label, startMin, endMin)
    }

    private fun toMinutes(hhmm: String, fallback: Int): Int {
        val parts = hhmm.split(":")
        if (parts.size != 2) return fallback
        val h = parts[0].trim().toIntOrNull() ?: return fallback
        val m = parts[1].trim().toIntOrNull() ?: return fallback
        return h * 60 + m
    }

    private fun computeCurrentState(
        teacherName: String,
        updateTime: String,
        lessons: List<TeacherLesson>,
        cal: Calendar
    ): WidgetState {
        if (lessons.isEmpty()) {
            return WidgetState(
                teacherName = teacherName,
                updateTime = updateTime,
                statusBadge = "СЕГОДНЯ НЕТ УРОКОВ",
                statusColor = 0xFF68D391.toInt(),
                mainTitle = "Свободный день",
                mainRoom = "отдых",
                mainSubtitle = "Уроков по расписанию не найдено",
                nextLines = emptyList()
            )
        }

        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val activeIdx = lessons.indexOfFirst { nowMin < it.endMin }

        if (activeIdx == -1) {
            return WidgetState(
                teacherName = teacherName,
                updateTime = updateTime,
                statusBadge = "УРОКИ ЗАКОНЧИЛИСЬ",
                statusColor = 0xFF8A94A6.toInt(),
                mainTitle = "На сегодня всё",
                mainRoom = "✓",
                mainSubtitle = "Всего уроков было: ${lessons.count { !it.isWindow && !it.isCancelled }}",
                nextLines = emptyList()
            )
        }

        val current = lessons[activeIdx]
        val isOngoing = nowMin >= current.startMin

        val badge = when {
            current.isCancelled -> "УРОК ОТМЕНЁН"
            current.isWindow -> "СЕЙЧАС ОКНО • ${current.timeStr}"
            isOngoing -> "ИДЁТ СЕЙЧАС • до ${current.timeStr.substringAfter("–")}"
            else -> {
                val diff = current.startMin - nowMin
                if (diff <= 60) "ЧЕРЕЗ $diff МИН • в ${current.timeStr.substringBefore("–")}"
                else "ДАЛЕЕ • в ${current.timeStr.substringBefore("–")}"
            }
        }

        val badgeColor = when {
            current.isCancelled || current.isExchange -> 0xFFFC8181.toInt()
            current.isWindow -> 0xFFF6AD55.toInt()
            isOngoing -> 0xFF68D391.toInt()
            else -> 0xFF63B3ED.toInt()
        }

        val exchMark = if (current.isExchange && !current.isCancelled) " • ЗАМЕНА" else ""
        val subtitle = "${current.num} урок (${current.timeStr}) • ${current.subject}$exchMark"

        val upcoming = lessons.drop(activeIdx + 1).take(3).map { l ->
            val startT = l.timeStr.substringBefore("–")
            val text = when {
                l.isCancelled -> "${l.num} | $startT | ${l.className} — ОТМЕНА"
                l.isWindow -> "${l.num} | $startT | Окно"
                else -> "${l.num} | $startT | ${l.className} • ${l.subject} (каб. ${l.room})"
            }
            Pair(text, l.isExchange || l.isCancelled)
        }

        return WidgetState(
            teacherName = teacherName,
            updateTime = updateTime,
            statusBadge = badge,
            statusColor = badgeColor,
            mainTitle = current.className,
            mainRoom = if (current.isWindow) "окно" else "каб. ${current.room}",
            mainSubtitle = subtitle,
            nextLines = upcoming
        )
    }
}

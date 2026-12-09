package ru.schedule.widget

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

data class Lesson(val number: Int, val subject: String, val room: String)
data class SmartNote(val id: String, val date: String?, val subject: String?, val text: String)

enum class WidgetTheme(
    val key: String,
    val title: String,
    val drawableName: String,
    val fallbackBg: Int,
    val accentColor: Int
) {
    BLUE("blue", "Синяя (классика)", "widget_bg", Color.parseColor("#E6141C2E"), Color.parseColor("#7AA2F7")),
    GLASS("glass", "Стекло", "widget_bg_glass", Color.parseColor("#B3121622"), Color.parseColor("#89DDFF")),
    GRAPHITE("graphite", "Графит", "widget_bg_graphite", Color.parseColor("#EC181A1F"), Color.parseColor("#C0CAF5")),
    VIOLET("violet", "Фиолетовая", "widget_bg_violet", Color.parseColor("#E61E1633"), Color.parseColor("#BB9AF7"));

    companion object {
        fun fromKey(key: String?): WidgetTheme = values().firstOrNull { it.key == key } ?: GLASS
    }
}

object ScheduleStorage {
    const val WORKER_URL = "https://school-schedule-ai.masinagetkontakt.workers.dev"
    const val SECRET_PIN = "9037"

    private const val PREFS = "schedule_prefs_v2"

    val BELLS = mapOf(
        1 to (8 * 60 + 30 to 9 * 60 + 10),
        2 to (9 * 60 + 20 to 10 * 60 + 0),
        3 to (10 * 60 + 20 to 11 * 60 + 0),
        4 to (11 * 60 + 15 to 11 * 60 + 55),
        5 to (12 * 60 + 5 to 12 * 60 + 45),
        6 to (13 * 60 + 0 to 13 * 60 + 40),
        7 to (14 * 60 + 0 to 14 * 60 + 40)
    )

    val NATIVE_ROOMS = mapOf(
        "классный час" to "66",
        "русский язык" to "66",
        "литература" to "66",
        "геометрия" to "45",
        "алгебра" to "45",
        "вис" to "45",
        "география" to "42",
        "физика" to "30",
        "информатика" to "36",
        "химия" to "52"
    )

    val DEFAULT_WAKE_TIMES = mapOf(
        1 to "07:15",
        2 to "07:35",
        3 to "08:05",
        4 to "08:45",
        5 to "09:35",
        6 to "10:35"
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun tomorrowKey(): String {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    fun formatMinutes(totalMin: Int): String = "%02d:%02d".format(totalMin / 60, totalMin % 60)

    fun parseTimeToMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return h * 60 + m
    }

    // Автоматический перенос «Завтра» -> «Сегодня» после полуночи
    fun checkDayRollover(ctx: Context) {
        val p = prefs(ctx)
        val today = todayKey()
        val lastDate = p.getString("last_active_date", null)
        if (lastDate != null && lastDate != today) {
            val tomorrowList = getLessons(ctx, "tomorrow")
            if (tomorrowList.isNotEmpty()) {
                saveLessons(ctx, "today", tomorrowList)
                saveLessons(ctx, "tomorrow", emptyList())
            }
        }
        if (lastDate != today) {
            p.edit().putString("last_active_date", today).apply()
        }
    }

    fun isRoomReplaced(subject: String, room: String): Boolean {
        if (room.isBlank()) return false
        val native = NATIVE_ROOMS[subject.trim().lowercase(Locale("ru"))] ?: return false
        return native != room.trim()
    }

    fun saveLessons(ctx: Context, day: String, lessons: List<Lesson>) {
        val arr = JSONArray()
        lessons.sortedBy { it.number }.forEach {
            arr.put(JSONObject().apply {
                put("number", it.number)
                put("subject", it.subject)
                put("room", it.room)
            })
        }
        prefs(ctx).edit().putString("lessons_$day", arr.toString()).apply()
    }

    fun getLessons(ctx: Context, day: String): MutableList<Lesson> {
        val raw = prefs(ctx).getString("lessons_$day", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val list = mutableListOf<Lesson>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(Lesson(o.getInt("number"), o.getString("subject"), o.optString("room", "")))
        }
        return list.sortedBy { it.number }.toMutableList()
    }

    fun getDateLabel(ctx: Context): String = prefs(ctx).getString("date_label", "") ?: ""
    fun setDateLabel(ctx: Context, label: String) = prefs(ctx).edit().putString("date_label", label).apply()

    fun getCanteenTime(ctx: Context): String = prefs(ctx).getString("canteen_time", "13:40") ?: "13:40"
    fun setCanteenTime(ctx: Context, time: String) = prefs(ctx).edit().putString("canteen_time", time).apply()

    // Тема и шрифт виджета
    fun getTheme(ctx: Context): WidgetTheme = WidgetTheme.fromKey(prefs(ctx).getString("widget_theme", "glass"))
    fun setTheme(ctx: Context, theme: WidgetTheme) = prefs(ctx).edit().putString("widget_theme", theme.key).apply()

    // 0 = мелкий (12sp), 1 = обычный (13.5sp), 2 = крупный (15sp)
    fun getFontSizeMode(ctx: Context): Int = prefs(ctx).getInt("font_size_mode", 1)
    fun setFontSizeMode(ctx: Context, mode: Int) = prefs(ctx).edit().putInt("font_size_mode", mode.coerceIn(0, 2)).apply()

    fun getLessonFontSp(ctx: Context): Float = when (getFontSizeMode(ctx)) {
        0 -> 12f
        2 -> 15f
        else -> 13.5f
    }

    // Автосинхронизация с ботом каждые 10 минут
    fun isAutoSyncEnabled(ctx: Context) = prefs(ctx).getBoolean("auto_sync", true)
    fun setAutoSyncEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("auto_sync", v).apply()

    fun getLastSyncTs(ctx: Context) = prefs(ctx).getLong("last_sync_ts", 0L)
    fun setLastSyncTs(ctx: Context, ts: Long) = prefs(ctx).edit().putLong("last_sync_ts", ts).apply()

    // Переключатели
    fun isProgressBarEnabled(ctx: Context) = prefs(ctx).getBoolean("show_progress", true)
    fun setProgressBarEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("show_progress", v).apply()

    fun isAutoSilentEnabled(ctx: Context) = prefs(ctx).getBoolean("auto_silent", false)
    fun setAutoSilentEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("auto_silent", v).apply()

    fun isHomeToday(ctx: Context) = prefs(ctx).getString("home_date", "") == todayKey()
    fun setHomeToday(ctx: Context, home: Boolean) =
        prefs(ctx).edit().putString("home_date", if (home) todayKey() else "").apply()

    fun isPeCheckedFor(ctx: Context, dateKey: String) = prefs(ctx).getString("pe_checked_date", "") == dateKey
    fun setPeCheckedFor(ctx: Context, dateKey: String) = prefs(ctx).edit().putString("pe_checked_date", dateKey).apply()

    // Скрытый режим под паролем 9037
    fun isSecretUnlocked(ctx: Context) = prefs(ctx).getBoolean("secret_unlocked", false)
    fun setSecretUnlocked(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("secret_unlocked", v).apply()

    fun getWakeTime(ctx: Context, lessonNumber: Int): String {
        val key = lessonNumber.coerceIn(1, 6)
        return prefs(ctx).getString("wake_$key", DEFAULT_WAKE_TIMES[key]) ?: DEFAULT_WAKE_TIMES[key]!!
    }

    fun setWakeTime(ctx: Context, lessonNumber: Int, time: String) {
        prefs(ctx).edit().putString("wake_$lessonNumber", time).apply()
    }

    // Умные ИИ-заметки
    fun getSmartNotes(ctx: Context): MutableList<SmartNote> {
        val raw = prefs(ctx).getString("smart_notes", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val res = mutableListOf<SmartNote>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            res.add(
                SmartNote(
                    o.getString("id"),
                    if (o.isNull("date")) null else o.optString("date"),
                    if (o.isNull("subject")) null else o.optString("subject"),
                    o.getString("text")
                )
            )
        }
        return res
    }

    fun saveSmartNotes(ctx: Context, notes: List<SmartNote>) {
        val arr = JSONArray()
        notes.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("date", it.date ?: JSONObject.NULL)
                put("subject", it.subject ?: JSONObject.NULL)
                put("text", it.text)
            })
        }
        prefs(ctx).edit().putString("smart_notes", arr.toString()).apply()
    }

    fun addSmartNote(ctx: Context, note: SmartNote) {
        val list = getSmartNotes(ctx)
        list.add(note)
        saveSmartNotes(ctx, list)
    }

    fun removeSmartNote(ctx: Context, id: String) {
        saveSmartNotes(ctx, getSmartNotes(ctx).filterNot { it.id == id })
    }

    fun isSchoolOverForToday(ctx: Context): Boolean {
        val todayLessons = getLessons(ctx, "today").filter { !it.subject.equals("Кейс", true) }
        if (todayLessons.isEmpty()) return false
        val lastNum = todayLessons.maxOf { it.number }
        val lastEndMin = BELLS[lastNum]?.second ?: (14 * 60 + 40)
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return nowMin >= lastEndMin
    }

    // Живая строка статуса (текущий урок / перемена / до начала уроков)
    fun buildLiveStatus(ctx: Context): String {
        if (isHomeToday(ctx)) return "🏠 Я сегодня дома (таймеры на паузе)"

        val todayLessons = getLessons(ctx, "today").filter { !it.subject.equals("Кейс", true) }
        if (todayLessons.isEmpty()) return "📅 На сегодня уроков нет"

        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        // 1. Идёт урок?
        for (l in todayLessons) {
            val range = BELLS[l.number] ?: continue
            if (nowMin in range.first until range.second) {
                val left = range.second - nowMin
                val roomPart = if (l.room.isNotBlank()) " (${l.room})" else ""
                return "▶ Сейчас: ${l.number}. ${l.subject}$roomPart • ост. $left мин"
            }
        }

        // 2. До следующего урока (утро или перемена)
        val nextLesson = todayLessons.firstOrNull { (BELLS[it.number]?.first ?: 9999) > nowMin }
        if (nextLesson != null) {
            val nextStart = BELLS[nextLesson.number]!!.first
            val diff = nextStart - nowMin
            val firstStart = BELLS[todayLessons.first().number]?.first ?: (8 * 60 + 30)
            val diffStr = if (diff >= 60) "${diff / 60} ч ${diff % 60} мин" else "$diff мин"
            return if (nowMin < firstStart) {
                "⏰ К ${nextLesson.number}-му (${formatMinutes(nextStart)}) • через $diffStr"
            } else {
                val roomPart = if (nextLesson.room.isNotBlank()) " (${nextLesson.room})" else ""
                "☕ Перемена • до ${nextLesson.number}. ${nextLesson.subject}$roomPart $diffStr"
            }
        }

        return "✅ Уроки на сегодня закончились"
    }
}

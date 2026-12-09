package ru.schedule.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

data class Lesson(val number: Int, val subject: String, val room: String)
data class SmartNote(val id: String, val date: String?, val subject: String?, val text: String)

object ScheduleStorage {
    // Вставь сюда адрес своего Cloudflare Worker
    const val WORKER_URL = "https://school-schedule-ai.masinagetkontakt.workers.dev"
    const val SECRET_PIN = "9037"

    private const val PREFS = "schedule_prefs_v2"

    // Расписание звонков (начало и конец в минутах от 00:00)
    val BELLS = mapOf(
        1 to (8 * 60 + 30 to 9 * 60 + 10),
        2 to (9 * 60 + 20 to 10 * 60 + 0),
        3 to (10 * 60 + 20 to 11 * 60 + 0),
        4 to (11 * 60 + 15 to 11 * 60 + 55),
        5 to (12 * 60 + 5 to 12 * 60 + 45),
        6 to (13 * 60 + 0 to 13 * 60 + 40),
        7 to (14 * 60 + 0 to 14 * 60 + 40)
    )

    // «Родные» кабинеты 10А тех (несовпадение подсветится как замена)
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

    fun isRoomReplaced(subject: String, room: String): Boolean {
        if (room.isBlank()) return false
        val native = NATIVE_ROOMS[subject.trim().lowercase(Locale("ru"))] ?: return false
        return native != room.trim()
    }

    // --- Уроки (day = "today" | "tomorrow") ---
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

    fun getCanteenTime(ctx: Context): String = prefs(ctx).getString("canteen_time", "13:40") ?: "13:40"
    fun setCanteenTime(ctx: Context, time: String) = prefs(ctx).edit().putString("canteen_time", time).apply()

    // --- Настройки ---
    fun isProgressBarEnabled(ctx: Context) = prefs(ctx).getBoolean("show_progress", true)
    fun setProgressBarEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("show_progress", v).apply()

    fun isAutoSilentEnabled(ctx: Context) = prefs(ctx).getBoolean("auto_silent", false)
    fun setAutoSilentEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("auto_silent", v).apply()

    fun isHomeToday(ctx: Context) = prefs(ctx).getString("home_date", "") == todayKey()
    fun setHomeToday(ctx: Context, home: Boolean) =
        prefs(ctx).edit().putString("home_date", if (home) todayKey() else "").apply()

    fun isPeCheckedFor(ctx: Context, dateKey: String) = prefs(ctx).getString("pe_checked_date", "") == dateKey
    fun setPeCheckedFor(ctx: Context, dateKey: String) = prefs(ctx).edit().putString("pe_checked_date", dateKey).apply()

    // --- Секретный режим (под паролем 9037) ---
    fun isSecretUnlocked(ctx: Context) = prefs(ctx).getBoolean("secret_unlocked", false)
    fun setSecretUnlocked(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("secret_unlocked", v).apply()

    fun getWakeTime(ctx: Context, lessonNumber: Int): String {
        val key = lessonNumber.coerceIn(1, 6)
        return prefs(ctx).getString("wake_$key", DEFAULT_WAKE_TIMES[key]) ?: DEFAULT_WAKE_TIMES[key]!!
    }

    fun setWakeTime(ctx: Context, lessonNumber: Int, time: String) {
        prefs(ctx).edit().putString("wake_$lessonNumber", time).apply()
    }

    // --- Умные ИИ-заметки ---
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

    // --- Проверка: закончились ли сегодня уроки ---
    fun isSchoolOverForToday(ctx: Context): Boolean {
        val todayLessons = getLessons(ctx, "today").filter { !it.subject.equals("Кейс", true) }
        if (todayLessons.isEmpty()) return true
        val lastNum = todayLessons.maxOf { it.number }
        val lastEndMin = BELLS[lastNum]?.second ?: (14 * 60 + 40)
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return nowMin >= lastEndMin
    }
}

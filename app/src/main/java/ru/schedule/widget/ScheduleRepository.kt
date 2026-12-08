package ru.schedule.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.Locale

data class LessonEntry(
    val subject: String = "",
    val room: String = ""
) {
    val isEmpty: Boolean get() = subject.isBlank()
}

enum class DisplayMode {
    AUTO,
    TODAY,
    TOMORROW
}

enum class WidgetTheme(val title: String) {
    GLASS("🌑 Матовое стекло (под обои)"),
    GRAPHITE("🖤 Тёмный графит"),
    OLIVE("🌿 Хвойный / хаки"),
    CLEAR("🪟 Прозрачная дымка"),
    BLUE("🔵 Классический синий"),
    VIOLET("🟣 Глубокий индиго")
}

enum class CanteenMode {
    USUAL,
    EARLY_1245,
    CUSTOM,
    NONE
}

data class CanteenSetting(
    val mode: CanteenMode = CanteenMode.USUAL,
    val customHour: Int = 13,
    val customMinute: Int = 30
) {
    fun resolveTime(): LocalTime? {
        return when (mode) {
            CanteenMode.USUAL -> LocalTime.of(13, 30)
            CanteenMode.EARLY_1245 -> LocalTime.of(12, 45)
            CanteenMode.CUSTOM -> LocalTime.of(
                customHour.coerceIn(0, 23),
                customMinute.coerceIn(0, 59)
            )
            CanteenMode.NONE -> null
        }
    }

    fun formatLabel(): String {
        return when (mode) {
            CanteenMode.USUAL -> "13:30 (как обычно)"
            CanteenMode.EARLY_1245 -> "12:45"
            CanteenMode.CUSTOM -> String.format(
                Locale.US,
                "%02d:%02d (своё время)",
                customHour.coerceIn(0, 23),
                customMinute.coerceIn(0, 59)
            )
            CanteenMode.NONE -> "Без столовой"
        }
    }
}

class ScheduleRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "school_schedule_prefs"
        private const val KEY_TODAY_DATE = "today_date"
        private const val KEY_TODAY_LESSONS = "today_lessons"
        private const val KEY_TOMORROW_LESSONS = "tomorrow_lessons"
        private const val KEY_TODAY_CANTEEN = "today_canteen"
        private const val KEY_TOMORROW_CANTEEN = "tomorrow_canteen"
        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_WIDGET_THEME = "widget_theme"
        private const val KEY_WORKER_URL = "worker_url"
        private const val KEY_CLASS_NAME = "class_name"
        private const val KEY_INITIALIZED = "initialized_v1"
    }

    init {
        if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
            seedInitialSample()
            prefs.edit()
                .putString(KEY_TODAY_DATE, LocalDate.now().toString())
                .putBoolean(KEY_INITIALIZED, true)
                .apply()
        }
    }

    private fun seedInitialSample() {
        val sample = MutableList(BellSchedule.slots.size) { LessonEntry() }
        sample[0] = LessonEntry("Классный час", "66")
        sample[1] = LessonEntry("Геометрия", "45")
        sample[2] = LessonEntry("Русский язык", "66")
        sample[3] = LessonEntry("География", "42")
        sample[4] = LessonEntry("Физика", "30")
        sample[5] = LessonEntry("Информатика", "36")
        saveTodayLessonsRaw(sample)
        saveTomorrowLessonsRaw(List(BellSchedule.slots.size) { LessonEntry() })
        saveTodayCanteenRaw(CanteenSetting())
        saveTomorrowCanteenRaw(CanteenSetting())
    }

    fun checkAndRolloverIfNeeded(): Boolean {
        val today = LocalDate.now()
        val savedDateStr = prefs.getString(KEY_TODAY_DATE, null)
        if (savedDateStr == null) {
            prefs.edit().putString(KEY_TODAY_DATE, today.toString()).apply()
            return false
        }

        val savedDate = try {
            LocalDate.parse(savedDateStr)
        } catch (e: Exception) {
            prefs.edit().putString(KEY_TODAY_DATE, today.toString()).apply()
            return false
        }

        val diff = ChronoUnit.DAYS.between(savedDate, today)
        if (diff <= 0L) return false

        val tomorrow = getTomorrowLessonsRaw()
        val hasTomorrow = tomorrow.any { !it.isEmpty }

        if (diff == 1L) {
            if (hasTomorrow) {
                saveTodayLessonsRaw(tomorrow)
                saveTomorrowLessonsRaw(List(BellSchedule.slots.size) { LessonEntry() })
                saveTodayCanteenRaw(getTomorrowCanteenRaw())
                saveTomorrowCanteenRaw(CanteenSetting())
            } else {
                saveTodayLessonsRaw(List(BellSchedule.slots.size) { LessonEntry() })
                saveTodayCanteenRaw(CanteenSetting())
                saveTomorrowCanteenRaw(CanteenSetting())
            }
        } else {
            saveTodayLessonsRaw(List(BellSchedule.slots.size) { LessonEntry() })
            saveTodayCanteenRaw(CanteenSetting())
            saveTomorrowCanteenRaw(CanteenSetting())
        }

        prefs.edit().putString(KEY_TODAY_DATE, today.toString()).apply()
        return true
    }

    fun getTodayLessons(): List<LessonEntry> {
        checkAndRolloverIfNeeded()
        return getTodayLessonsRaw()
    }

    fun getTomorrowLessons(): List<LessonEntry> {
        checkAndRolloverIfNeeded()
        return getTomorrowLessonsRaw()
    }

    fun saveTodayLessons(lessons: List<LessonEntry>) {
        prefs.edit().putString(KEY_TODAY_DATE, LocalDate.now().toString()).apply()
        saveTodayLessonsRaw(lessons)
    }

    fun saveTomorrowLessons(lessons: List<LessonEntry>) {
        prefs.edit().putString(KEY_TODAY_DATE, LocalDate.now().toString()).apply()
        saveTomorrowLessonsRaw(lessons)
    }

    fun getTodayCanteen(): CanteenSetting {
        checkAndRolloverIfNeeded()
        return getTodayCanteenRaw()
    }

    fun getTomorrowCanteen(): CanteenSetting {
        checkAndRolloverIfNeeded()
        return getTomorrowCanteenRaw()
    }

    fun saveTodayCanteen(setting: CanteenSetting) {
        prefs.edit().putString(KEY_TODAY_DATE, LocalDate.now().toString()).apply()
        saveTodayCanteenRaw(setting)
    }

    fun saveTomorrowCanteen(setting: CanteenSetting) {
        prefs.edit().putString(KEY_TODAY_DATE, LocalDate.now().toString()).apply()
        saveTomorrowCanteenRaw(setting)
    }

    fun getDisplayMode(): DisplayMode {
        val raw = prefs.getString(KEY_DISPLAY_MODE, DisplayMode.AUTO.name)
        return try {
            DisplayMode.valueOf(raw ?: DisplayMode.AUTO.name)
        } catch (e: Exception) {
            DisplayMode.AUTO
        }
    }

    fun setDisplayMode(mode: DisplayMode) {
        prefs.edit().putString(KEY_DISPLAY_MODE, mode.name).apply()
    }

    fun getWidgetTheme(): WidgetTheme {
        val raw = prefs.getString(KEY_WIDGET_THEME, WidgetTheme.GLASS.name)
        return try {
            WidgetTheme.valueOf(raw ?: WidgetTheme.GLASS.name)
        } catch (e: Exception) {
            WidgetTheme.GLASS
        }
    }

    fun setWidgetTheme(theme: WidgetTheme) {
        prefs.edit().putString(KEY_WIDGET_THEME, theme.name).apply()
    }

    fun getWorkerUrl(): String {
        return prefs.getString(KEY_WORKER_URL, "") ?: ""
    }

    fun setWorkerUrl(url: String) {
        prefs.edit().putString(KEY_WORKER_URL, url.trim()).apply()
    }

    fun getClassName(): String {
        return prefs.getString(KEY_CLASS_NAME, "10А тех") ?: "10А тех"
    }

    fun setClassName(name: String) {
        val clean = name.trim().ifEmpty { "10А тех" }
        prefs.edit().putString(KEY_CLASS_NAME, clean).apply()
    }

    fun promoteTomorrowToToday() {
        val tomorrow = getTomorrowLessonsRaw()
        saveTodayLessons(tomorrow)
        saveTomorrowLessons(List(BellSchedule.slots.size) { LessonEntry() })
        saveTodayCanteen(getTomorrowCanteenRaw())
        saveTomorrowCanteen(CanteenSetting())
    }

    fun copyTodayToTomorrow() {
        val today = getTodayLessonsRaw()
        saveTomorrowLessons(today)
        saveTomorrowCanteen(getTodayCanteenRaw())
    }

    private fun getTodayLessonsRaw(): List<LessonEntry> {
        return decodeLessons(prefs.getString(KEY_TODAY_LESSONS, null))
    }

    private fun getTomorrowLessonsRaw(): List<LessonEntry> {
        return decodeLessons(prefs.getString(KEY_TOMORROW_LESSONS, null))
    }

    private fun saveTodayLessonsRaw(lessons: List<LessonEntry>) {
        prefs.edit().putString(KEY_TODAY_LESSONS, encodeLessons(lessons)).apply()
    }

    private fun saveTomorrowLessonsRaw(lessons: List<LessonEntry>) {
        prefs.edit().putString(KEY_TOMORROW_LESSONS, encodeLessons(lessons)).apply()
    }

    private fun getTodayCanteenRaw(): CanteenSetting {
        return decodeCanteen(prefs.getString(KEY_TODAY_CANTEEN, null))
    }

    private fun getTomorrowCanteenRaw(): CanteenSetting {
        return decodeCanteen(prefs.getString(KEY_TOMORROW_CANTEEN, null))
    }

    private fun saveTodayCanteenRaw(setting: CanteenSetting) {
        prefs.edit().putString(KEY_TODAY_CANTEEN, encodeCanteen(setting)).apply()
    }

    private fun saveTomorrowCanteenRaw(setting: CanteenSetting) {
        prefs.edit().putString(KEY_TOMORROW_CANTEEN, encodeCanteen(setting)).apply()
    }

    private fun encodeCanteen(setting: CanteenSetting): String {
        return "${setting.mode.name}:${setting.customHour}:${setting.customMinute}"
    }

    private fun decodeCanteen(raw: String?): CanteenSetting {
        if (raw.isNullOrBlank()) return CanteenSetting()
        return try {
            val parts = raw.split(":")
            val mode = CanteenMode.valueOf(parts[0])
            val h = parts.getOrNull(1)?.toIntOrNull() ?: 13
            val m = parts.getOrNull(2)?.toIntOrNull() ?: 30
            CanteenSetting(mode, h, m)
        } catch (e: Exception) {
            CanteenSetting()
        }
    }

    private fun encodeLessons(lessons: List<LessonEntry>): String {
        val arr = JSONArray()
        for (i in BellSchedule.slots.indices) {
            val item = lessons.getOrNull(i) ?: LessonEntry()
            val obj = JSONObject()
            obj.put("subject", item.subject.trim())
            obj.put("room", item.room.trim())
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeLessons(raw: String?): List<LessonEntry> {
        val count = BellSchedule.slots.size
        if (raw.isNullOrBlank()) return List(count) { LessonEntry() }
        return try {
            val arr = JSONArray(raw)
            List(count) { i ->
                if (i < arr.length()) {
                    val obj = arr.getJSONObject(i)
                    LessonEntry(
                        subject = obj.optString("subject", ""),
                        room = obj.optString("room", "")
                    )
                } else {
                    LessonEntry()
                }
            }
        } catch (e: Exception) {
            List(count) { LessonEntry() }
        }
    }
}

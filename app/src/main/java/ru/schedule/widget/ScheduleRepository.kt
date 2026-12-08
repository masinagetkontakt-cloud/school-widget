package ru.schedule.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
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
        private const val DEFAULT_WORKER_URL = "https://school-schedule-ai.masinagetkontakt.workers.dev"
        private const val KEY_TODAY_DATE = "today_date"
        private const val KEY_TODAY_LESSONS = "today_lessons"
        private const val KEY_TOMORROW_LESSONS = "tomorrow_lessons"
        private const val KEY_TODAY_CANTEEN = "today_canteen"
        private const val KEY_TOMORROW_CANTEEN = "tomorrow_canteen"
        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_WIDGET_THEME = "widget_theme"
        private const val KEY_WORKER_URL = "worker_url"
        private const val KEY_CLASS_NAME = "class_name"
        private const val KEY_LAST_CLOUD_SYNC = "last_cloud_sync_ts"
        private const val KEY_LAST_POLL_ATTEMPT = "last_poll_attempt_ts"
        private const val KEY_INITIALIZED = "initialized_v1"

        private const val POLL_INTERVAL_MS = 10 * 60 * 1000L // 10 минут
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

    /**
     * Разрешает фоновый опрос бота только днём (07:00 - 23:00) и не чаще раза в 10 минут.
     */
    fun shouldAutoPollCloud(): Boolean {
        val nowHour = LocalTime.now().hour
        if (nowHour < 7 || nowHour >= 23) return false

        val nowMs = System.currentTimeMillis()
        val lastAttempt = prefs.getLong(KEY_LAST_POLL_ATTEMPT, 0L)
        if (nowMs - lastAttempt < POLL_INTERVAL_MS) return false

        prefs.edit().putLong(KEY_LAST_POLL_ATTEMPT, nowMs).apply()
        return true
    }

    fun syncFromBotCloud(forceApply: Boolean = false): Boolean {
        val baseUrl = getWorkerUrl().trimEnd('/')
        if (baseUrl.isBlank()) return false

        prefs.edit().putLong(KEY_LAST_POLL_ATTEMPT, System.currentTimeMillis()).apply()

        return try {
            val encodedClass = URLEncoder.encode(getClassName(), "UTF-8")
            val url = URL("$baseUrl/latest?class=$encodedClass")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
            }
            if (conn.responseCode !in 200..299) return false

            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(text)
            if (json.optBoolean("empty", false)) return false

            val updatedAt = json.optLong("updatedAt", 0L)
            val lastApplied = prefs.getLong(KEY_LAST_CLOUD_SYNC, 0L)
            if (!forceApply && updatedAt > 0L && updatedAt <= lastApplied) {
                return false
            }

            val newLessons = MutableList(BellSchedule.slots.size) { LessonEntry() }
            val arr = json.optJSONArray("lessons") ?: return false
            var hasAny = false

            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val slotIdx = obj.optInt("number", i + 1) - 1
                if (slotIdx in newLessons.indices) {
                    val rawSubj = obj.optString("subject", "").trim()
                    val rawRoom = obj.optString("room", "").trim()
                    if (rawSubj.isNotEmpty()) {
                        hasAny = true
                        val matched = SubjectCatalog.subjects.firstOrNull {
                            it.name.equals(rawSubj, ignoreCase = true)
                        }
                        val finalSubj = matched?.name ?: rawSubj
                        val finalRoom = rawRoom.ifEmpty { matched?.defaultRoom ?: "" }
                        newLessons[slotIdx] = LessonEntry(finalSubj, finalRoom)
                    }
                }
            }

            if (!hasAny) return false

            saveTomorrowLessons(newLessons)

            val canteenStr = json.optString("canteenTime", "").trim()
            val match = Regex("""(\d{1,2}):(\d{2})""").find(canteenStr)
            if (match != null) {
                val h = match.groupValues[1].toIntOrNull() ?: 13
                val m = match.groupValues[2].toIntOrNull() ?: 30
                val canteen = when {
                    h == 13 && m == 30 -> CanteenSetting(CanteenMode.USUAL, 13, 30)
                    h == 12 && m == 45 -> CanteenSetting(CanteenMode.EARLY_1245, 12, 45)
                    else -> CanteenSetting(CanteenMode.CUSTOM, h, m)
                }
                saveTomorrowCanteen(canteen)
            }

            if (updatedAt > 0L) {
                prefs.edit().putLong(KEY_LAST_CLOUD_SYNC, updatedAt).apply()
            }
            true
        } catch (_: Exception) {
            false
        }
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
        val saved = prefs.getString(KEY_WORKER_URL, null)
        return if (saved.isNullOrBlank()) DEFAULT_WORKER_URL else saved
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

package ru.schedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class ScheduleWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TICK = "ru.schedule.widget.ACTION_TICK"
        const val ACTION_PE_DONE = "ru.schedule.widget.ACTION_PE_DONE"
        const val ACTION_SYNC = "ru.schedule.widget.ACTION_SYNC"

        fun updateAllWidgets(ctx: Context) = updateAll(ctx)

        fun updateAll(ctx: Context, skipAutoSync: Boolean = false) {
            ScheduleStorage.checkDayRollover(ctx)
            SilentModeManager.syncForCurrentTime(ctx)

            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, ScheduleWidgetProvider::class.java))
            for (id in ids) {
                renderWidget(ctx, manager, id)
            }
            scheduleNextTick(ctx)

            if (!skipAutoSync && ScheduleStorage.isAutoSyncEnabled(ctx)) {
                val elapsed = System.currentTimeMillis() - ScheduleStorage.getLastSyncTs(ctx)
                if (elapsed >= 10 * 60 * 1000L) {
                    syncFromCloudAsync(ctx)
                }
            }
        }

        fun syncFromCloudAsync(ctx: Context, targetDayOverride: String? = null, onDone: ((Boolean, Int) -> Unit)? = null) {
            thread {
                try {
                    val conn = URL("${ScheduleStorage.WORKER_URL}/latest").openConnection() as HttpURLConnection
                    conn.connectTimeout = 8000
                    conn.readTimeout = 8000
                    val text = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(text)
                    val arr = json.optJSONArray("lessons")
                    val list = mutableListOf<Lesson>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            list.add(Lesson(o.getInt("number"), o.getString("subject"), o.optString("room", "")))
                        }
                    }
                    val canteen = json.optString("canteenTime", "13:40")
                    val dateLabel = json.optString("dateLabel", "")

                    val targetDay = targetDayOverride
                        ?: if (ScheduleStorage.isSchoolOverForToday(ctx)) "tomorrow" else "today"

                    if (list.isNotEmpty()) {
                        ScheduleStorage.saveLessons(ctx, targetDay, list)
                    }
                    ScheduleStorage.setCanteenTime(ctx, canteen)
                    if (dateLabel.isNotBlank()) ScheduleStorage.setDateLabel(ctx, dateLabel)
                    ScheduleStorage.setLastSyncTs(ctx, System.currentTimeMillis())

                    updateAll(ctx, skipAutoSync = true)
                    onDone?.invoke(true, list.size)
                } catch (_: Exception) {
                    onDone?.invoke(false, 0)
                }
            }
        }

        private fun subjectEmoji(subject: String): String {
            val s = subject.lowercase(Locale("ru"))
            return when {
                s.contains("физик") -> "⚡"
                s.contains("алгебр") || s.contains("вис") -> "📈"
                s.contains("геометр") -> "📐"
                s.contains("русск") -> "✍️"
                s.contains("литератур") -> "📖"
                s.contains("информат") -> "💻"
                s.contains("хим") -> "🧪"
                s.contains("физ") -> "🏃"
                s.contains("истор") -> "🏛️"
                s.contains("географ") -> "🌍"
                s.contains("англ") -> "🇬🇧"
                s.contains("класс") -> "🗣️"
                s.contains("биол") -> "🧬"
                s.contains("обзр") || s.contains("обж") -> "🛡️"
                else -> "📘"
            }
        }

        private fun shortSubjectName(subject: String): String {
            return when {
                subject.equals("Русский язык", true) -> "Русский"
                subject.equals("Английский язык", true) -> "Английский"
                subject.equals("Классный час", true) -> "Кл. час"
                subject.equals("Обществознание", true) -> "Общество"
                else -> subject
            }
        }

        private fun renderWidget(ctx: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_schedule)
            val theme = ScheduleStorage.getTheme(ctx)

            // Фон виджета (по умолчанию стеклянный widget_bg_glass)
            val bgResId = ctx.resources.getIdentifier(theme.drawableName, "drawable", ctx.packageName)
            if (bgResId != 0) {
                views.setInt(R.id.widgetRoot, "setBackgroundResource", bgResId)
            } else {
                val glassId = ctx.resources.getIdentifier("widget_bg_glass", "drawable", ctx.packageName)
                if (glassId != 0) {
                    views.setInt(R.id.widgetRoot, "setBackgroundResource", glassId)
                } else {
                    views.setInt(R.id.widgetRoot, "setBackgroundColor", theme.fallbackBg)
                }
            }

            // Клики: левая карточка открывает приложение, кнопка ↻ обновляет из бота
            val openIntent = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.leftCard, openIntent)

            val syncIntent = PendingIntent.getBroadcast(
                ctx, 105,
                Intent(ctx, ScheduleWidgetProvider::class.java).apply { action = ACTION_SYNC },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btnWidgetSync, syncIntent)

            val isOver = ScheduleStorage.isSchoolOverForToday(ctx)
            val tomorrowLessons = ScheduleStorage.getLessons(ctx, "tomorrow")
            val showTomorrow = isOver || (ScheduleStorage.getLessons(ctx, "today").isEmpty() && tomorrowLessons.isNotEmpty())
            val dayKey = if (showTomorrow) "tomorrow" else "today"
            val targetDate = if (showTomorrow) ScheduleStorage.tomorrowKey() else ScheduleStorage.todayKey()
            val lessons = ScheduleStorage.getLessons(ctx, dayKey)

            val cal = Calendar.getInstance()
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

            // Выбираем главный урок для левой карточки
            val focusIndex = if (showTomorrow || lessons.isEmpty()) {
                0
            } else {
                val idx = lessons.indexOfFirst { l ->
                    val end = ScheduleStorage.BELLS[l.number]?.second ?: 9999
                    nowMin < end
                }
                if (idx >= 0) idx else 0
            }

            val canteen = ScheduleStorage.getCanteenTime(ctx)
            val canteenSuffix = if (canteen.isNotBlank()) " • 🍽️ $canteen" else ""

            if (lessons.isEmpty()) {
                views.setTextViewText(R.id.tvLeftTopHeader, if (showTomorrow) "ЗАВТРА" else "СЕГОДНЯ")
                views.setTextViewText(R.id.tvSubjectIcon, "✨")
                views.setTextViewText(R.id.tvMainSubject, "Уроков нет")
                views.setViewVisibility(R.id.tvMainRoomPill, View.GONE)
                views.setTextViewText(R.id.tvMainTimeRange, "Свободно")
                views.setTextViewText(R.id.tvMainSubStatus, "Нажми ↻ чтобы загрузить")
                views.setTextViewText(R.id.tvLessonDots, "")
                views.setTextViewText(R.id.tvNextLessonsList, "Список пуст")
            } else {
                val mainLesson = lessons[focusIndex]
                val range = ScheduleStorage.BELLS[mainLesson.number]
                val dayTag = if (showTomorrow) "ЗАВТРА" else "СЕГОДНЯ"
                views.setTextViewText(R.id.tvLeftTopHeader, "$dayTag • ${mainLesson.number} УРОК")
                views.setTextViewText(R.id.tvSubjectIcon, subjectEmoji(mainLesson.subject))
                views.setTextViewText(R.id.tvMainSubject, shortSubjectName(mainLesson.subject))

                // Капсула кабинета с красной подсветкой при замене
                if (mainLesson.room.isNotBlank()) {
                    views.setViewVisibility(R.id.tvMainRoomPill, View.VISIBLE)
                    val replaced = ScheduleStorage.isRoomReplaced(mainLesson.subject, mainLesson.room)
                    views.setTextViewText(
                        R.id.tvMainRoomPill,
                        if (replaced) "каб. ${mainLesson.room}!" else "каб. ${mainLesson.room}"
                    )
                    views.setTextColor(
                        R.id.tvMainRoomPill,
                        if (replaced) Color.parseColor("#FF5555") else Color.parseColor("#E2E8F8")
                    )
                } else {
                    views.setViewVisibility(R.id.tvMainRoomPill, View.GONE)
                }

                // Интервал времени и статус
                if (range != null) {
                    val startStr = ScheduleStorage.formatMinutes(range.first)
                    val endStr = ScheduleStorage.formatMinutes(range.second)
                    views.setTextViewText(R.id.tvMainTimeRange, "$startStr–$endStr")

                    val statusLine = when {
                        ScheduleStorage.isHomeToday(ctx) && !showTomorrow -> "🏠 Дома (пауза)$canteenSuffix"
                        !showTomorrow && nowMin in range.first until range.second ->
                            "Идёт урок • ост. ${range.second - nowMin} м$canteenSuffix"
                        !showTomorrow && nowMin < range.first ->
                            "Через ${range.first - nowMin} мин$canteenSuffix"
                        else -> "Начало в $startStr$canteenSuffix"
                    }
                    views.setTextViewText(R.id.tvMainSubStatus, statusLine)
                } else {
                    views.setTextViewText(R.id.tvMainTimeRange, "${mainLesson.number} урок")
                    views.setTextViewText(R.id.tvMainSubStatus, "По расписанию$canteenSuffix")
                }

                // Точки-индикаторы уроков внизу левой карточки
                val dots = lessons.indices.joinToString(" ") { idx -> if (idx == focusIndex) "●" else "○" }
                views.setTextViewText(R.id.tvLessonDots, dots)

                // Правая колонка «ДАЛЬШЕ» (следующие уроки в 2 строки на каждый)
                val nextList = lessons.drop(focusIndex + 1)
                val ssb = SpannableStringBuilder()
                if (nextList.isEmpty()) {
                    ssb.append("Больше уроков нет")
                    ssb.setSpan(ForegroundColorSpan(Color.parseColor("#9AA5CE")), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else {
                    nextList.take(4).forEachIndexed { i, l ->
                        val lRange = ScheduleStorage.BELLS[l.number]
                        val emoji = subjectEmoji(l.subject)
                        val titleStart = ssb.length
                        ssb.append("$emoji ${shortSubjectName(l.subject)}\n")
                        ssb.setSpan(ForegroundColorSpan(Color.WHITE), titleStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(StyleSpan(Typeface.BOLD), titleStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                        val subStart = ssb.length
                        val timePart = lRange?.let { ScheduleStorage.formatMinutes(it.first) } ?: "${l.number} ур."
                        val replaced = ScheduleStorage.isRoomReplaced(l.subject, l.room)
                        val roomPart = when {
                            l.room.isBlank() -> ""
                            replaced -> " • каб. ${l.room}!"
                            else -> " • каб. ${l.room}"
                        }
                        ssb.append("$timePart$roomPart")
                        val subColor = if (replaced) Color.parseColor("#FF5555") else Color.parseColor("#A5B0CC")
                        ssb.setSpan(ForegroundColorSpan(subColor), subStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(RelativeSizeSpan(0.86f), subStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                        if (i < nextList.take(4).lastIndex) ssb.append("\n\n")
                    }
                }
                views.setTextViewText(R.id.tvNextLessonsList, ssb)
                views.setTextViewTextSize(R.id.tvNextLessonsList, TypedValue.COMPLEX_UNIT_SP, ScheduleStorage.getLessonFontSp(ctx) - 1f)
            }

            // Прогресс-бар дня
            val realLessons = lessons.filter { !it.subject.equals("Кейс", true) }
            val showProgress = !showTomorrow &&
                ScheduleStorage.isProgressBarEnabled(ctx) &&
                !ScheduleStorage.isHomeToday(ctx) &&
                realLessons.isNotEmpty()
            if (showProgress) {
                val firstStart = ScheduleStorage.BELLS[realLessons.first().number]?.first ?: (8 * 60 + 30)
                val lastEnd = ScheduleStorage.BELLS[realLessons.last().number]?.second ?: (14 * 60 + 40)
                val pct = (((nowMin - firstStart).toFloat() / (lastEnd - firstStart).coerceAtLeast(1)) * 100)
                    .toInt().coerceIn(0, 100)
                views.setViewVisibility(R.id.pbSchoolDay, View.VISIBLE)
                views.setProgressBar(R.id.pbSchoolDay, 100, pct, false)
            } else {
                views.setViewVisibility(R.id.pbSchoolDay, View.GONE)
            }

            // Плашка формы на физ-ру
            val hasPe = lessons.any {
                it.subject.lowercase().contains("физ") && !it.subject.lowercase().contains("кейс")
            }
            if (hasPe && !ScheduleStorage.isPeCheckedFor(ctx, targetDate)) {
                views.setViewVisibility(R.id.layoutPeBanner, View.VISIBLE)
                val peIntent = PendingIntent.getBroadcast(
                    ctx, 101,
                    Intent(ctx, ScheduleWidgetProvider::class.java).apply {
                        action = ACTION_PE_DONE
                        putExtra("date_key", targetDate)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.btnPeYes, peIntent)
            } else {
                views.setViewVisibility(R.id.layoutPeBanner, View.GONE)
            }

            // Секретный блок (сон с 22:00 + ИИ-заметки)
            if (ScheduleStorage.isSecretUnlocked(ctx)) {
                val sleepLine = computeSleepLine(ctx, if (tomorrowLessons.isNotEmpty()) tomorrowLessons else lessons)
                if (sleepLine != null) {
                    views.setViewVisibility(R.id.tvSleepInfo, View.VISIBLE)
                    views.setTextViewText(R.id.tvSleepInfo, sleepLine)
                } else {
                    views.setViewVisibility(R.id.tvSleepInfo, View.GONE)
                }

                val activeNotes = ScheduleStorage.getSmartNotes(ctx).filter { note ->
                    note.date == null || note.date == targetDate || note.date == ScheduleStorage.todayKey()
                }
                if (activeNotes.isNotEmpty()) {
                    views.setViewVisibility(R.id.tvSmartNotes, View.VISIBLE)
                    views.setTextViewText(R.id.tvSmartNotes, "📌 ${activeNotes.first().text}")
                } else {
                    views.setViewVisibility(R.id.tvSmartNotes, View.GONE)
                }
            } else {
                views.setViewVisibility(R.id.tvSleepInfo, View.GONE)
                views.setViewVisibility(R.id.tvSmartNotes, View.GONE)
            }

            manager.updateAppWidget(widgetId, views)
        }

        private fun computeSleepLine(ctx: Context, upcomingLessons: List<Lesson>): String? {
            val cal = Calendar.getInstance()
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val nowMin = hour * 60 + cal.get(Calendar.MINUTE)
            if (hour in 11..21) return null

            val firstReal = upcomingLessons.firstOrNull { !it.subject.equals("Кейс", true) } ?: return null
            val wakeStr = ScheduleStorage.getWakeTime(ctx, firstReal.number)
            val wakeMin = ScheduleStorage.parseTimeToMinutes(wakeStr) ?: return null

            val diffMin = if (hour >= 22) (24 * 60 - nowMin) + wakeMin else wakeMin - nowMin
            if (diffMin <= 0) return null

            return "😴 Сон: ${diffMin / 60}ч ${diffMin % 60}м (подъём $wakeStr)"
        }

        private fun scheduleNextTick(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(ctx, ScheduleWidgetProvider::class.java).apply { action = ACTION_TICK }
            val pi = PendingIntent.getBroadcast(
                ctx, 202, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val nextTrigger = System.currentTimeMillis() + 60_000L
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC, nextTrigger, pi)
            } catch (_: SecurityException) {
                am.set(AlarmManager.RTC, nextTrigger, pi)
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_PE_DONE -> {
                val dateKey = intent.getStringExtra("date_key") ?: return
                ScheduleStorage.setPeCheckedFor(context, dateKey)
                updateAll(context, skipAutoSync = true)
            }
            ACTION_SYNC -> syncFromCloudAsync(context)
            ACTION_TICK -> updateAll(context)
        }
    }
}

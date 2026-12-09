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
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import kotlin.concurrent.thread

class ScheduleWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TICK = "ru.schedule.widget.ACTION_TICK"
        const val ACTION_PE_DONE = "ru.schedule.widget.ACTION_PE_DONE"
        const val ACTION_SYNC = "ru.schedule.widget.ACTION_SYNC"

        // Алиас для совместимости со старым BootReceiver.kt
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

            // Фоновая автосинхронизация с облаком раз в 10 минут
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

        private fun renderWidget(ctx: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_schedule)
            val theme = ScheduleStorage.getTheme(ctx)

            // Применяем твои оригинальные скруглённые фоны из res/drawable/
            val bgResId = ctx.resources.getIdentifier(theme.drawableName, "drawable", ctx.packageName)
            if (bgResId != 0) {
                views.setInt(R.id.widgetRoot, "setBackgroundResource", bgResId)
            } else {
                val fallbackId = ctx.resources.getIdentifier("widget_bg", "drawable", ctx.packageName)
                if (fallbackId != 0) {
                    views.setInt(R.id.widgetRoot, "setBackgroundResource", fallbackId)
                } else {
                    views.setInt(R.id.widgetRoot, "setBackgroundColor", theme.fallbackBg)
                }
            }

            val isOver = ScheduleStorage.isSchoolOverForToday(ctx)
            val tomorrowLessons = ScheduleStorage.getLessons(ctx, "tomorrow")
            val showTomorrow = isOver || (ScheduleStorage.getLessons(ctx, "today").isEmpty() && tomorrowLessons.isNotEmpty())
            val dayKey = if (showTomorrow) "tomorrow" else "today"
            val targetDate = if (showTomorrow) ScheduleStorage.tomorrowKey() else ScheduleStorage.todayKey()
            val lessons = ScheduleStorage.getLessons(ctx, dayKey)

            val cal = Calendar.getInstance()
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

            // Шапка + таймер до столовой
            val canteen = ScheduleStorage.getCanteenTime(ctx)
            val canteenPart = buildCanteenHeader(canteen, showTomorrow, nowMin)
            val dayTitle = if (showTomorrow) "Завтра" else "Сегодня"
            views.setTextViewText(R.id.tvWidgetHeader, "$dayTitle$canteenPart")
            views.setTextColor(R.id.tvWidgetHeader, theme.accentColor)

            // Клик по шапке -> открыть приложение; клик по ↻ -> мгновенная синхра из бота
            val openIntent = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.tvWidgetHeader, openIntent)
            views.setOnClickPendingIntent(R.id.tvWidgetLessons, openIntent)

            val syncIntent = PendingIntent.getBroadcast(
                ctx, 105,
                Intent(ctx, ScheduleWidgetProvider::class.java).apply { action = ACTION_SYNC },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btnWidgetSync, syncIntent)

            // Живая строка таймера (текущий урок / перемена / обратный отсчёт)
            if (!showTomorrow) {
                views.setViewVisibility(R.id.tvWidgetStatus, View.VISIBLE)
                views.setTextViewText(R.id.tvWidgetStatus, ScheduleStorage.buildLiveStatus(ctx))
            } else {
                val firstNext = lessons.firstOrNull { !it.subject.equals("Кейс", true) }
                val nextHint = if (firstNext != null) {
                    val startStr = ScheduleStorage.BELLS[firstNext.number]?.first?.let { ScheduleStorage.formatMinutes(it) } ?: "08:30"
                    "⏰ Завтра к ${firstNext.number}-му уроку ($startStr)"
                } else {
                    "✨ Завтра свободный день"
                }
                views.setViewVisibility(R.id.tvWidgetStatus, View.VISIBLE)
                views.setTextViewText(R.id.tvWidgetStatus, nextHint)
            }

            // Прогресс-бар учебного дня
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

                views.setViewVisibility(R.id.layoutProgress, View.VISIBLE)
                views.setProgressBar(R.id.pbSchoolDay, 100, pct, false)
                views.setTextViewText(R.id.tvProgressPct, "$pct%")
            } else {
                views.setViewVisibility(R.id.layoutProgress, View.GONE)
            }

            // Список уроков с цветным выделением текущего урока, прошедших и заменённых кабинетов (!)
            val ssb = SpannableStringBuilder()
            if (lessons.isEmpty()) {
                ssb.append("Уроков нет — нажми ↻ для загрузки из бота")
                ssb.setSpan(ForegroundColorSpan(Color.parseColor("#9AA5CE")), 0, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                lessons.forEachIndexed { index, l ->
                    val range = ScheduleStorage.BELLS[l.number]
                    val isCurrent = !showTomorrow && range != null && nowMin in range.first until range.second
                    val isPast = !showTomorrow && range != null && nowMin >= range.second
                    val isReplaced = ScheduleStorage.isRoomReplaced(l.subject, l.room)

                    val lineStart = ssb.length
                    val prefix = if (isCurrent) "▶ " else ""
                    val timeHint = if (range != null) "${ScheduleStorage.formatMinutes(range.first)}  " else ""
                    ssb.append("$prefix${l.number}. $timeHint${l.subject}")

                    val baseColor = when {
                        isCurrent -> Color.WHITE
                        isPast -> Color.parseColor("#6E7690")
                        else -> Color.parseColor("#E6ECFF")
                    }
                    ssb.setSpan(ForegroundColorSpan(baseColor), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (isCurrent) {
                        ssb.setSpan(StyleSpan(Typeface.BOLD), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }

                    if (l.room.isNotBlank()) {
                        val roomStart = ssb.length
                        ssb.append(if (isReplaced) "  [${l.room}!]" else "  (${l.room})")
                        val roomColor = when {
                            isReplaced -> Color.parseColor("#FFB86C")
                            isPast -> Color.parseColor("#565E78")
                            else -> theme.accentColor
                        }
                        ssb.setSpan(ForegroundColorSpan(roomColor), roomStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (isReplaced) {
                            ssb.setSpan(StyleSpan(Typeface.BOLD), roomStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    if (index < lessons.lastIndex) ssb.append("\n")
                }
            }
            views.setTextViewText(R.id.tvWidgetLessons, ssb)
            views.setTextViewTextSize(R.id.tvWidgetLessons, TypedValue.COMPLEX_UNIT_SP, ScheduleStorage.getLessonFontSp(ctx))

            // Чек-лист физ-ры строго в дни с очной физкультурой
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

            // Секретный блок (только при разблокированном 9037)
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
                    val notesText = activeNotes.joinToString("\n") { n ->
                        val prefix = if (n.date == ScheduleStorage.tomorrowKey()) "Завтра: " else ""
                        "📌 $prefix${n.text}"
                    }
                    views.setViewVisibility(R.id.tvSmartNotes, View.VISIBLE)
                    views.setTextViewText(R.id.tvSmartNotes, notesText)
                } else {
                    views.setViewVisibility(R.id.tvSmartNotes, View.GONE)
                }
            } else {
                views.setViewVisibility(R.id.tvSleepInfo, View.GONE)
                views.setViewVisibility(R.id.tvSmartNotes, View.GONE)
            }

            manager.updateAppWidget(widgetId, views)
        }

        private fun buildCanteenHeader(canteen: String, showTomorrow: Boolean, nowMin: Int): String {
            if (canteen.isBlank()) return ""
            if (!showTomorrow) {
                val cMin = ScheduleStorage.parseTimeToMinutes(canteen)
                if (cMin != null && cMin > nowMin && cMin - nowMin <= 120) {
                    return " • 🍽️ $canteen (через ${cMin - nowMin} м)"
                }
            }
            return " • 🍽️ $canteen"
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

            return "😴 Сон: ${diffMin / 60} ч ${diffMin % 60} мин (подъём $wakeStr)"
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

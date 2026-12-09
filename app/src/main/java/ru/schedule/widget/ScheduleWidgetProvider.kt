package ru.schedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.util.Calendar

class ScheduleWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TICK = "ru.schedule.widget.ACTION_TICK"
        const val ACTION_PE_DONE = "ru.schedule.widget.ACTION_PE_DONE"

        fun updateAll(ctx: Context) {
            SilentModeManager.syncForCurrentTime(ctx)
            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, ScheduleWidgetProvider::class.java))
            for (id in ids) {
                renderWidget(ctx, manager, id)
            }
            scheduleNextTick(ctx)
        }

        private fun renderWidget(ctx: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_schedule)
            val isOver = ScheduleStorage.isSchoolOverForToday(ctx)
            val showTomorrow = isOver
            val dayKey = if (showTomorrow) "tomorrow" else "today"
            val targetDate = if (showTomorrow) ScheduleStorage.tomorrowKey() else ScheduleStorage.todayKey()
            val lessons = ScheduleStorage.getLessons(ctx, dayKey)

            // Заголовок и столовая
            val canteen = ScheduleStorage.getCanteenTime(ctx)
            val dayTitle = if (showTomorrow) "Завтра" else "Сегодня"
            val canteenLabel = if (canteen.isNotBlank()) " • 🍽️ $canteen" else ""
            views.setTextViewText(R.id.tvWidgetHeader, "$dayTitle$canteenLabel")

            // Клик по заголовку открывает приложение
            val openIntent = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.tvWidgetHeader, openIntent)

            // Прогресс дня (только во время уроков сегодня и если не включен режим «Я дома»)
            val showProgress = !showTomorrow &&
                ScheduleStorage.isProgressBarEnabled(ctx) &&
                !ScheduleStorage.isHomeToday(ctx) &&
                lessons.isNotEmpty()

            if (showProgress) {
                val firstStart = ScheduleStorage.BELLS[lessons.first().number]?.first ?: (8 * 60 + 30)
                val lastEnd = ScheduleStorage.BELLS[lessons.last().number]?.second ?: (14 * 60 + 40)
                val cal = Calendar.getInstance()
                val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                val pct = (((nowMin - firstStart).toFloat() / (lastEnd - firstStart).coerceAtLeast(1)) * 100)
                    .toInt().coerceIn(0, 100)

                views.setViewVisibility(R.id.layoutProgress, View.VISIBLE)
                views.setProgressBar(R.id.pbSchoolDay, 100, pct, false)
                views.setTextViewText(R.id.tvProgressPct, "День: $pct%")
            } else {
                views.setViewVisibility(R.id.layoutProgress, View.GONE)
            }

            // Список уроков с подсветкой заменённых кабинетов (!)
            val bodyText = if (lessons.isEmpty()) {
                "Уроков нет — можно отдыхать"
            } else {
                lessons.joinToString("\n") { l ->
                    val replaced = ScheduleStorage.isRoomReplaced(l.subject, l.room)
                    val roomStr = when {
                        l.room.isBlank() -> ""
                        replaced -> "  [${l.room}!]"
                        else -> "  (${l.room})"
                    }
                    "${l.number}. ${l.subject}$roomStr"
                }
            }
            views.setTextViewText(R.id.tvWidgetLessons, bodyText)

            // Чек-лист формы на физ-ру (строго в дни с очной физ-рой)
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

            // Секретный блок: Сон с 22:00 + ИИ-заметки
            if (ScheduleStorage.isSecretUnlocked(ctx)) {
                val sleepLine = computeSleepLine(ctx, lessons)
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

        private fun computeSleepLine(ctx: Context, upcomingLessons: List<Lesson>): String? {
            val cal = Calendar.getInstance()
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val nowMin = hour * 60 + cal.get(Calendar.MINUTE)

            // Показываем только с 22:00 вечера и до утреннего подъёма
            if (hour in 11..21) return null

            val firstReal = upcomingLessons.firstOrNull { !it.subject.equals("Кейс", true) } ?: return null
            val wakeStr = ScheduleStorage.getWakeTime(ctx, firstReal.number)
            val parts = wakeStr.split(":")
            if (parts.size != 2) return null
            val wakeMin = parts[0].toInt() * 60 + parts[1].toInt()

            val diffMin = if (hour >= 22) (24 * 60 - nowMin) + wakeMin else wakeMin - nowMin
            if (diffMin <= 0) return null

            val h = diffMin / 60
            val m = diffMin % 60
            return "😴 Сон: $h ч $m мин (подъём в $wakeStr)"
        }

        private fun scheduleNextTick(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(ctx, ScheduleWidgetProvider::class.java).apply { action = ACTION_TICK }
            val pi = PendingIntent.getBroadcast(
                ctx, 202, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // Обновление раз в 1 минуту для точного переключения звонков и счётчика сна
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
                updateAll(context)
            }
            ACTION_TICK -> updateAll(context)
        }
    }
}

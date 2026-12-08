package ru.schedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object WidgetAlarmScheduler {

    private const val REQUEST_CODE_TICK = 4001

    fun scheduleNextTick(context: Context, isLiveActiveWindow: Boolean) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildTickPendingIntent(context)

        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()

        val nextTriggerMillis = if (isLiveActiveWindow) {
            // Update right at the start of the next minute (+500ms buffer) so timer stays exact
            val nextMinute = now.plusMinutes(1).withSecond(0).withNano(500_000_000)
            nextMinute.atZone(zone).toInstant().toEpochMilli()
        } else {
            // Outside active school hours: wake up either at 05:30 before school or at midnight for rollover
            val todayFiveThirty = LocalDate.now().atTime(5, 30)
            val nextMidnight = LocalDate.now().plusDays(1).atTime(0, 1)
            val target = if (now.isBefore(todayFiveThirty)) {
                todayFiveThirty
            } else {
                nextMidnight
            }
            target.atZone(zone).toInstant().toEpochMilli()
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC,
                        nextTriggerMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC,
                        nextTriggerMillis,
                        pendingIntent
                    )
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC,
                    nextTriggerMillis,
                    pendingIntent
                )
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC,
                nextTriggerMillis,
                pendingIntent
            )
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(buildTickPendingIntent(context))
    }

    private fun buildTickPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ScheduleWidgetProvider::class.java).apply {
            action = ScheduleWidgetProvider.ACTION_TICK
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_TICK,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

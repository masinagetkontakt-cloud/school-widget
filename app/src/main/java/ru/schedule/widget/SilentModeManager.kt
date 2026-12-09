package ru.schedule.widget

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import java.util.Calendar

object SilentModeManager {
    private const val PREFS = "silent_state_prefs"

    fun syncForCurrentTime(ctx: Context) {
        if (!ScheduleStorage.isAutoSilentEnabled(ctx) || ScheduleStorage.isHomeToday(ctx)) {
            restoreIfMutedByApp(ctx)
            return
        }

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return

        val todayLessons = ScheduleStorage.getLessons(ctx, "today")
            .filter { !it.subject.equals("Кейс", true) }

        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        val inLessonNow = todayLessons.any { lesson ->
            val range = ScheduleStorage.BELLS[lesson.number] ?: return@any false
            nowMin in range.first until range.second
        }

        if (inLessonNow) {
            muteForLesson(ctx)
        } else {
            restoreIfMutedByApp(ctx)
        }
    }

    private fun muteForLesson(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("muted_by_app", false)) return

        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val currentMode = audio.ringerMode

        // Если уже полный беззвучный — не трогаем, хозяин сам выключил
        if (currentMode == AudioManager.RINGER_MODE_SILENT) return

        // Запоминаем NORMAL или VIBRATE и переводим в полный SILENT
        if (currentMode == AudioManager.RINGER_MODE_NORMAL || currentMode == AudioManager.RINGER_MODE_VIBRATE) {
            prefs.edit()
                .putInt("prev_mode", currentMode)
                .putBoolean("muted_by_app", true)
                .apply()
            try {
                audio.ringerMode = AudioManager.RINGER_MODE_SILENT
            } catch (_: SecurityException) {
            }
        }
    }

    fun restoreIfMutedByApp(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("muted_by_app", false)) return

        val prevMode = prefs.getInt("prev_mode", AudioManager.RINGER_MODE_NORMAL)
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            audio.ringerMode = prevMode
        } catch (_: SecurityException) {
        }
        prefs.edit().putBoolean("muted_by_app", false).apply()
    }
}

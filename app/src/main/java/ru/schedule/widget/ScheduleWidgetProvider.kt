package ru.schedule.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import kotlin.concurrent.thread

class ScheduleWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "ru.schedule.widget.ACTION_REFRESH"
        const val ACTION_TICK = "ru.schedule.widget.ACTION_TICK"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, ScheduleWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            val repo = ScheduleRepository(context)
            val today = repo.getTodayLessons()
            val tomorrow = repo.getTomorrowLessons()
            val todayCanteen = repo.getTodayCanteen()
            val tomorrowCanteen = repo.getTomorrowCanteen()
            val mode = repo.getDisplayMode()
            val theme = repo.getWidgetTheme()
            val state = ScheduleCalculator.compute(
                today,
                tomorrow,
                mode,
                todayCanteen,
                tomorrowCanteen
            )

            for (appWidgetId in ids) {
                val views = buildRemoteViews(context, state, theme)
                manager.updateAppWidget(appWidgetId, views)
            }

            WidgetAlarmScheduler.scheduleNextTick(context, state.isLiveActiveWindow)
        }

        private fun buildRemoteViews(
            context: Context,
            state: WidgetUiState,
            theme: WidgetTheme
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)

            val bgRes = when (theme) {
                WidgetTheme.GLASS -> R.drawable.widget_bg_glass
                WidgetTheme.GRAPHITE -> R.drawable.widget_bg_graphite
                WidgetTheme.OLIVE -> R.drawable.widget_bg_olive
                WidgetTheme.CLEAR -> R.drawable.widget_bg_clear
                WidgetTheme.BLUE -> R.drawable.widget_bg
                WidgetTheme.VIOLET -> R.drawable.widget_bg_violet
            }
            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)

            val secondaryColor = when (theme) {
                WidgetTheme.BLUE -> Color.parseColor("#BDD9FF")
                WidgetTheme.VIOLET -> Color.parseColor("#D4C7FF")
                WidgetTheme.OLIVE -> Color.parseColor("#C5D6C5")
                else -> Color.parseColor("#B8C2CC")
            }
            views.setTextColor(R.id.tv_widget_header, secondaryColor)
            views.setTextColor(R.id.tv_widget_subtitle, secondaryColor)
            views.setTextColor(R.id.tv_next_empty, secondaryColor)

            views.setTextViewText(R.id.tv_widget_header, state.headerLabel)
            views.setTextViewText(R.id.tv_widget_emoji, state.emoji)
            views.setTextViewText(R.id.tv_widget_subject, state.subjectTitle)
            views.setTextViewText(R.id.tv_widget_time, state.timeRangeText)

            val compactCanteen = state.canteenBannerText
                .replace("Столовая в ", "")
                .trim()
            val combinedSubtitle = if (compactCanteen.isNotEmpty()) {
                "${state.subtitleText} • $compactCanteen"
            } else {
                state.subtitleText
            }
            views.setTextViewText(R.id.tv_widget_subtitle, combinedSubtitle)

            if (state.roomText.isNotBlank()) {
                views.setTextViewText(R.id.tv_widget_room, state.roomText)
                views.setViewVisibility(R.id.tv_widget_room, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.tv_widget_room, View.GONE)
            }

            val dotIds = intArrayOf(
                R.id.dot_0, R.id.dot_1, R.id.dot_2,
                R.id.dot_3, R.id.dot_4, R.id.dot_5,
                R.id.dot_6, R.id.dot_7, R.id.dot_8
            )
            for (i in dotIds.indices) {
                if (i < state.totalDots) {
                    views.setViewVisibility(dotIds[i], View.VISIBLE)
                    val resId = when {
                        state.activeDotIndex >= state.totalDots -> R.drawable.widget_dot_active
                        i == state.activeDotIndex -> R.drawable.widget_dot_active
                        i < state.activeDotIndex -> R.drawable.widget_dot_done
                        else -> R.drawable.widget_dot_inactive
                    }
                    views.setImageViewResource(dotIds[i], resId)
                } else {
                    views.setViewVisibility(dotIds[i], View.GONE)
                }
            }

            val containerIds = intArrayOf(R.id.next_item_0, R.id.next_item_1, R.id.next_item_2)
            val titleIds = intArrayOf(R.id.tv_next_title_0, R.id.tv_next_title_1, R.id.tv_next_title_2)
            val metaIds = intArrayOf(R.id.tv_next_meta_0, R.id.tv_next_meta_1, R.id.tv_next_meta_2)

            if (state.upcomingItems.isEmpty()) {
                for (id in containerIds) views.setViewVisibility(id, View.GONE)
                views.setViewVisibility(R.id.tv_next_empty, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.tv_next_empty, View.GONE)
                for (i in containerIds.indices) {
                    val item = state.upcomingItems.getOrNull(i)
                    if (item != null) {
                        views.setViewVisibility(containerIds[i], View.VISIBLE)
                        views.setTextViewText(titleIds[i], "${item.emoji} ${item.shortName}")
                        views.setTextViewText(metaIds[i], item.timeAndRoom)
                        views.setTextColor(metaIds[i], secondaryColor)
                    } else {
                        views.setViewVisibility(containerIds[i], View.GONE)
                    }
                }
            }

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                1001,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPending)

            val refreshIntent = Intent(context, ScheduleWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                1002,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_widget_refresh, refreshPending)

            return views
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAllWidgets(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                updateAllWidgets(context)
                val appContext = context.applicationContext
                val pendingResult = goAsync()
                thread {
                    try {
                        if (ScheduleRepository(appContext).syncFromBotCloud(forceApply = true)) {
                            updateAllWidgets(appContext)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            ACTION_TICK,
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                updateAllWidgets(context)
                val appContext = context.applicationContext
                val repo = ScheduleRepository(appContext)
                if (repo.shouldAutoPollCloud()) {
                    val pendingResult = goAsync()
                    thread {
                        try {
                            if (repo.syncFromBotCloud(forceApply = false)) {
                                updateAllWidgets(appContext)
                            }
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        updateAllWidgets(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetAlarmScheduler.cancel(context)
    }
}

package ru.schedule.widget

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

data class UpcomingItem(
    val emoji: String,
    val shortName: String,
    val timeAndRoom: String
)

data class WidgetUiState(
    val headerLabel: String,
    val emoji: String,
    val subjectTitle: String,
    val timeRangeText: String,
    val subtitleText: String,
    val roomText: String,
    val canteenBannerText: String,
    val totalDots: Int,
    val activeDotIndex: Int,
    val upcomingItems: List<UpcomingItem>,
    val isLiveActiveWindow: Boolean
)

object ScheduleCalculator {

    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val rangeRegex = Regex("""(\d{1,2}):(\d{2})\D+(\d{1,2}):(\d{2})""")

    private data class TimelineEvent(
        val start: LocalTime,
        val end: LocalTime,
        val title: String,
        val shortTitle: String,
        val emoji: String,
        val roomFormatted: String,
        val slotLabel: String,
        val isLesson: Boolean
    )

    fun formatDayNominative(dayOfWeek: DayOfWeek): String {
        return when (dayOfWeek) {
            DayOfWeek.MONDAY -> "Понедельник"
            DayOfWeek.TUESDAY -> "Вторник"
            DayOfWeek.WEDNESDAY -> "Среда"
            DayOfWeek.THURSDAY -> "Четверг"
            DayOfWeek.FRIDAY -> "Пятница"
            DayOfWeek.SATURDAY -> "Суббота"
            DayOfWeek.SUNDAY -> "Воскресенье"
        }
    }

    fun compute(
        todayLessons: List<LessonEntry>,
        tomorrowLessons: List<LessonEntry>,
        mode: DisplayMode,
        todayCanteen: CanteenSetting = CanteenSetting(),
        tomorrowCanteen: CanteenSetting = CanteenSetting()
    ): WidgetUiState {
        val now = LocalTime.now()
        val todayEvents = buildEvents(todayLessons, todayCanteen)
        val tomorrowEvents = buildEvents(tomorrowLessons, tomorrowCanteen)

        return when (mode) {
            DisplayMode.TODAY -> computeTodayState(todayEvents, todayCanteen, now)
            DisplayMode.TOMORROW -> computeTomorrowState(tomorrowEvents, tomorrowCanteen)
            DisplayMode.AUTO -> {
                if (todayEvents.isNotEmpty() && now.isBefore(todayEvents.last().end)) {
                    computeTodayState(todayEvents, todayCanteen, now)
                } else if (tomorrowEvents.isNotEmpty()) {
                    computeTomorrowState(tomorrowEvents, tomorrowCanteen)
                } else if (todayEvents.isNotEmpty()) {
                    computeTodayState(todayEvents, todayCanteen, now)
                } else {
                    emptyState(todayCanteen)
                }
            }
        }
    }

    private fun formatCanteenBanner(canteen: CanteenSetting): String {
        val time = canteen.resolveTime() ?: return ""
        return "🍽️ Столовая в ${time.format(timeFormatter)}"
    }

    private fun buildEvents(
        lessons: List<LessonEntry>,
        canteen: CanteenSetting
    ): List<TimelineEvent> {
        val events = mutableListOf<TimelineEvent>()

        for (i in BellSchedule.slots.indices) {
            val entry = lessons.getOrNull(i) ?: continue
            if (entry.isEmpty) continue

            val slot = BellSchedule.slots[i]
            val (start, end) = parseSlotRange(slot.rangeFormatted(), i)
            events.add(
                TimelineEvent(
                    start = start,
                    end = end,
                    title = entry.subject,
                    shortTitle = SubjectCatalog.shortNameFor(entry.subject),
                    emoji = SubjectCatalog.emojiFor(entry.subject),
                    roomFormatted = SubjectCatalog.formatRoom(entry.room),
                    slotLabel = "${slot.number} урок",
                    isLesson = true
                )
            )
        }

        val canteenStart = canteen.resolveTime()
        if (canteenStart != null && events.isNotEmpty()) {
            val canteenEnd = canteenStart.plusMinutes(15)
            events.add(
                TimelineEvent(
                    start = canteenStart,
                    end = canteenEnd,
                    title = "Столовая",
                    shortTitle = "Столовая",
                    emoji = "🍽️",
                    roomFormatted = "",
                    slotLabel = "Обед",
                    isLesson = false
                )
            )
        }

        return events.sortedBy { it.start }
    }

    private fun parseSlotRange(rangeStr: String, fallbackIndex: Int): Pair<LocalTime, LocalTime> {
        val match = rangeRegex.find(rangeStr)
        if (match != null) {
            val sH = match.groupValues[1].toInt().coerceIn(0, 23)
            val sM = match.groupValues[2].toInt().coerceIn(0, 59)
            val eH = match.groupValues[3].toInt().coerceIn(0, 23)
            val eM = match.groupValues[4].toInt().coerceIn(0, 59)
            return LocalTime.of(sH, sM) to LocalTime.of(eH, eM)
        }
        val fallbackStart = LocalTime.of(8, 30).plusMinutes(fallbackIndex * 55L)
        return fallbackStart to fallbackStart.plusMinutes(40)
    }

    private fun computeTodayState(
        events: List<TimelineEvent>,
        canteen: CanteenSetting,
        now: LocalTime
    ): WidgetUiState {
        if (events.isEmpty()) return emptyState(canteen)

        val lessonEvents = events.filter { it.isLesson }
        val totalDots = lessonEvents.size.coerceAtMost(9)
        val banner = formatCanteenBanner(canteen)

        val activeIdx = events.indexOfFirst { !now.isBefore(it.start) && now.isBefore(it.end) }
        if (activeIdx >= 0) {
            val current = events[activeIdx]
            val minsLeft = ChronoUnit.MINUTES.between(now, current.end).coerceAtLeast(1)
            val completedLessons = lessonEvents.count { !it.start.isBefore(current.start) && it != current }
            val activeDot = (lessonEvents.size - completedLessons - (if (current.isLesson) 1 else 0))
                .coerceIn(0, (totalDots - 1).coerceAtLeast(0))

            return WidgetUiState(
                headerLabel = "СЕЙЧАС • ${current.slotLabel.uppercase()}",
                emoji = current.emoji,
                subjectTitle = current.title,
                timeRangeText = formatRange(current.start, current.end),
                subtitleText = "Осталось ${formatDuration(minsLeft)}",
                roomText = current.roomFormatted,
                canteenBannerText = if (current.isLesson) banner else "",
                totalDots = totalDots,
                activeDotIndex = activeDot,
                upcomingItems = events.drop(activeIdx + 1).take(3).map { it.toUpcomingItem() },
                isLiveActiveWindow = true
            )
        }

        val nextIdx = events.indexOfFirst { now.isBefore(it.start) }
        if (nextIdx >= 0) {
            val next = events[nextIdx]
            val minsUntil = ChronoUnit.MINUTES.between(now, next.start).coerceAtLeast(1)
            val header = if (nextIdx == 0) {
                "СКОРО • ${next.slotLabel.uppercase()}"
            } else {
                "ПЕРЕМЕНА • ДАЛЬШЕ ${next.slotLabel.uppercase()}"
            }
            val doneLessons = lessonEvents.count { !now.isBefore(it.end) }
            val activeDot = doneLessons.coerceIn(0, (totalDots - 1).coerceAtLeast(0))

            return WidgetUiState(
                headerLabel = header,
                emoji = next.emoji,
                subjectTitle = next.title,
                timeRangeText = formatRange(next.start, next.end),
                subtitleText = "Через ${formatDuration(minsUntil)}",
                roomText = next.roomFormatted,
                canteenBannerText = if (next.isLesson) banner else "",
                totalDots = totalDots,
                activeDotIndex = activeDot,
                upcomingItems = events.drop(nextIdx + 1).take(3).map { it.toUpcomingItem() },
                isLiveActiveWindow = (nextIdx > 0 || minsUntil <= 60)
            )
        }

        return WidgetUiState(
            headerLabel = "НА СЕГОДНЯ ВСЁ",
            emoji = "🎉",
            subjectTitle = "Уроки закончились",
            timeRangeText = "Отдых",
            subtitleText = "Заполни расписание на завтра",
            roomText = "",
            canteenBannerText = "",
            totalDots = totalDots,
            activeDotIndex = totalDots,
            upcomingItems = emptyList(),
            isLiveActiveWindow = false
        )
    }

    private fun computeTomorrowState(
        events: List<TimelineEvent>,
        canteen: CanteenSetting
    ): WidgetUiState {
        if (events.isEmpty()) return emptyState(canteen)
        val first = events.first()
        val totalDots = events.count { it.isLesson }.coerceAtMost(9)

        return WidgetUiState(
            headerLabel = "ЗАВТРА • ${first.slotLabel.uppercase()}",
            emoji = first.emoji,
            subjectTitle = first.title,
            timeRangeText = formatRange(first.start, first.end),
            subtitleText = "Начало в ${first.start.format(timeFormatter)}",
            roomText = first.roomFormatted,
            canteenBannerText = formatCanteenBanner(canteen),
            totalDots = totalDots,
            activeDotIndex = 0,
            upcomingItems = events.drop(1).take(3).map { it.toUpcomingItem() },
            isLiveActiveWindow = false
        )
    }

    private fun emptyState(canteen: CanteenSetting): WidgetUiState {
        return WidgetUiState(
            headerLabel = "РАСПИСАНИЕ",
            emoji = "📅",
            subjectTitle = "Уроков нет",
            timeRangeText = "Свободно",
            subtitleText = "Нажми, чтобы заполнить",
            roomText = "",
            canteenBannerText = formatCanteenBanner(canteen),
            totalDots = 0,
            activeDotIndex = 0,
            upcomingItems = emptyList(),
            isLiveActiveWindow = false
        )
    }

    private fun TimelineEvent.toUpcomingItem(): UpcomingItem {
        val timeStr = start.format(timeFormatter)
        val meta = if (roomFormatted.isNotEmpty()) "$timeStr • $roomFormatted" else timeStr
        return UpcomingItem(
            emoji = emoji,
            shortName = shortTitle,
            timeAndRoom = meta
        )
    }

    private fun formatRange(start: LocalTime, end: LocalTime): String {
        return "${start.format(timeFormatter)}–${end.format(timeFormatter)}"
    }

    private fun formatDuration(totalMinutes: Long): String {
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h > 0 && m > 0 -> "$h ч $m мин"
            h > 0 -> "$h ч"
            else -> "$m мин"
        }
    }
}

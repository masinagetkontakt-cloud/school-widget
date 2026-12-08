package ru.schedule.widget

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

data class ScheduledLesson(
    val slot: BellSlot,
    val entry: LessonEntry
)

data class UpcomingDisplayItem(
    val emoji: String,
    val shortName: String,
    val timeAndRoom: String
)

data class WidgetUiState(
    val headerLabel: String,
    val emoji: String,
    val subjectTitle: String,
    val roomText: String,
    val timeRangeText: String,
    val subtitleText: String,
    val upcomingItems: List<UpcomingDisplayItem>,
    val totalDots: Int,
    val activeDotIndex: Int, // -1 if none, >= totalDots if all completed
    val isLiveActiveWindow: Boolean // true if we need 1-minute updates for timer countdown
)

object ScheduleCalculator {

    fun compute(
        todayRaw: List<LessonEntry>,
        tomorrowRaw: List<LessonEntry>,
        mode: DisplayMode,
        now: LocalDateTime = LocalDateTime.now()
    ): WidgetUiState {
        val todayList = mapActive(todayRaw)
        val tomorrowList = mapActive(tomorrowRaw)
        val nowMin = now.hour * 60 + now.minute

        val todayHasRemaining = todayList.any { it.slot.endTotalMinutes > nowMin }

        val showTomorrow = when (mode) {
            DisplayMode.TODAY -> false
            DisplayMode.TOMORROW -> true
            DisplayMode.AUTO -> !todayHasRemaining && tomorrowList.isNotEmpty()
        }

        if (showTomorrow) {
            return buildTomorrowState(tomorrowList, now.toLocalDate().plusDays(1))
        }

        return buildTodayState(todayList, nowMin, now.toLocalDate())
    }

    private fun mapActive(entries: List<LessonEntry>): List<ScheduledLesson> {
        val list = mutableListOf<ScheduledLesson>()
        for (i in BellSchedule.slots.indices) {
            val entry = entries.getOrNull(i) ?: continue
            if (!entry.isEmpty) {
                list.add(ScheduledLesson(BellSchedule.slots[i], entry))
            }
        }
        return list
    }

    private fun buildTomorrowState(
        lessons: List<ScheduledLesson>,
        tomorrowDate: LocalDate
    ): WidgetUiState {
        if (lessons.isEmpty()) {
            return WidgetUiState(
                headerLabel = "ЗАВТРА",
                emoji = "📅",
                subjectTitle = "Расписание пусто",
                roomText = "",
                timeRangeText = "Нет уроков",
                subtitleText = "Нажми, чтобы заполнить",
                upcomingItems = emptyList(),
                totalDots = 0,
                activeDotIndex = -1,
                isLiveActiveWindow = false
            )
        }

        val first = lessons.first()
        val next = lessons.drop(1).take(3).map { toUpcomingItem(it) }
        val dayName = formatDayAccusative(tomorrowDate.dayOfWeek)

        return WidgetUiState(
            headerLabel = "СЛЕДУЮЩИЙ УРОК",
            emoji = SubjectCatalog.emojiFor(first.entry.subject),
            subjectTitle = first.entry.subject,
            roomText = SubjectCatalog.formatRoom(first.entry.room),
            timeRangeText = first.slot.rangeFormatted(),
            subtitleText = "Завтра · ${dayName.lowercase()}",
            upcomingItems = next,
            totalDots = lessons.size,
            activeDotIndex = 0,
            isLiveActiveWindow = false
        )
    }

    private fun buildTodayState(
        lessons: List<ScheduledLesson>,
        nowMin: Int,
        todayDate: LocalDate
    ): WidgetUiState {
        if (lessons.isEmpty()) {
            return WidgetUiState(
                headerLabel = "СЕГОДНЯ",
                emoji = "📅",
                subjectTitle = "Уроков нет",
                roomText = "",
                timeRangeText = "Свободно",
                subtitleText = "Нажми, чтобы добавить",
                upcomingItems = emptyList(),
                totalDots = 0,
                activeDotIndex = -1,
                isLiveActiveWindow = false
            )
        }

        // 1. Currently inside a lesson
        val currentIdx = lessons.indexOfFirst {
            nowMin >= it.slot.startTotalMinutes && nowMin < it.slot.endTotalMinutes
        }
        if (currentIdx != -1) {
            val current = lessons[currentIdx]
            val remainingMin = (current.slot.endTotalMinutes - nowMin).coerceAtLeast(1)
            val upcoming = lessons.drop(currentIdx + 1).take(3).map { toUpcomingItem(it) }

            return WidgetUiState(
                headerLabel = "ИДЁТ ${current.slot.number}-Й УРОК",
                emoji = SubjectCatalog.emojiFor(current.entry.subject),
                subjectTitle = current.entry.subject,
                roomText = SubjectCatalog.formatRoom(current.entry.room),
                timeRangeText = current.slot.rangeFormatted(),
                subtitleText = "До звонка ${formatDuration(remainingMin)}",
                upcomingItems = upcoming,
                totalDots = lessons.size,
                activeDotIndex = currentIdx,
                isLiveActiveWindow = true
            )
        }

        // 2. Before first lesson or during a break
        val nextIdx = lessons.indexOfFirst { it.slot.startTotalMinutes > nowMin }
        if (nextIdx != -1) {
            val nextLesson = lessons[nextIdx]
            val waitMin = (nextLesson.slot.startTotalMinutes - nowMin).coerceAtLeast(1)
            val upcoming = lessons.drop(nextIdx + 1).take(3).map { toUpcomingItem(it) }
            val isBreak = nextIdx > 0

            val header = if (isBreak) "ПЕРЕМЕНА · ${nextLesson.slot.number}-Й УРОК" else "СЛЕДУЮЩИЙ УРОК"
            val subtitle = if (isBreak) {
                "Через ${formatDuration(waitMin)}"
            } else {
                if (waitMin <= 180) {
                    "Сегодня · через ${formatDuration(waitMin)}"
                } else {
                    formatDayAccusative(todayDate.dayOfWeek)
                }
            }

            // Need minute updates if break or within 3 hours of first lesson
            val liveWindow = isBreak || waitMin <= 180

            return WidgetUiState(
                headerLabel = header,
                emoji = SubjectCatalog.emojiFor(nextLesson.entry.subject),
                subjectTitle = nextLesson.entry.subject,
                roomText = SubjectCatalog.formatRoom(nextLesson.entry.room),
                timeRangeText = nextLesson.slot.rangeFormatted(),
                subtitleText = subtitle,
                upcomingItems = upcoming,
                totalDots = lessons.size,
                activeDotIndex = nextIdx,
                isLiveActiveWindow = liveWindow
            )
        }

        // 3. All lessons for today are finished
        return WidgetUiState(
            headerLabel = "НА СЕГОДНЯ ВСЁ",
            emoji = "🎉",
            subjectTitle = "Уроки закончились",
            roomText = "",
            timeRangeText = "Отдых",
            subtitleText = "Заполни расписание на завтра",
            upcomingItems = emptyList(),
            totalDots = lessons.size,
            activeDotIndex = lessons.size,
            isLiveActiveWindow = false
        )
    }

    private fun toUpcomingItem(lesson: ScheduledLesson): UpcomingDisplayItem {
        val room = SubjectCatalog.formatRoom(lesson.entry.room)
        val info = if (room.isNotEmpty()) {
            "${lesson.slot.startFormatted()} · $room"
        } else {
            lesson.slot.startFormatted()
        }
        return UpcomingDisplayItem(
            emoji = SubjectCatalog.emojiFor(lesson.entry.subject),
            shortName = SubjectCatalog.shortNameFor(lesson.entry.subject),
            timeAndRoom = info
        )
    }

    fun formatDuration(totalMinutes: Int): String {
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h <= 0 -> "$m мин"
            m == 0 -> "$h ч"
            else -> "$h ч $m мин"
        }
    }

    fun formatDayAccusative(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "В понедельник"
        DayOfWeek.TUESDAY -> "Во вторник"
        DayOfWeek.WEDNESDAY -> "В среду"
        DayOfWeek.THURSDAY -> "В четверг"
        DayOfWeek.FRIDAY -> "В пятницу"
        DayOfWeek.SATURDAY -> "В субботу"
        DayOfWeek.SUNDAY -> "В воскресенье"
    }

    fun formatDayNominative(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "Понедельник"
        DayOfWeek.TUESDAY -> "Вторник"
        DayOfWeek.WEDNESDAY -> "Среда"
        DayOfWeek.THURSDAY -> "Четверг"
        DayOfWeek.FRIDAY -> "Пятница"
        DayOfWeek.SATURDAY -> "Суббота"
        DayOfWeek.SUNDAY -> "Воскресенье"
    }
}

package ru.schedule.widget

import java.util.Locale

data class BellSlot(
    val number: Int,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int
) {
    val startTotalMinutes: Int get() = startHour * 60 + startMinute
    val endTotalMinutes: Int get() = endHour * 60 + endMinute

    fun startFormatted(): String = String.format(Locale.US, "%d:%02d", startHour, startMinute)
    fun endFormatted(): String = String.format(Locale.US, "%d:%02d", endHour, endMinute)
    fun rangeFormatted(): String = "${startFormatted()} – ${endFormatted()}"
}

object BellSchedule {
    val slots: List<BellSlot> = listOf(
        BellSlot(1, 8, 30, 9, 10),
        BellSlot(2, 9, 20, 10, 0),
        BellSlot(3, 10, 20, 11, 0),
        BellSlot(4, 11, 15, 11, 55),
        BellSlot(5, 12, 5, 12, 45),
        BellSlot(6, 13, 0, 13, 40),
        BellSlot(7, 14, 0, 14, 40),
        BellSlot(8, 14, 55, 15, 35),
        BellSlot(9, 15, 50, 16, 30)
    )
}

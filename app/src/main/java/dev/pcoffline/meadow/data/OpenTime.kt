package dev.pcoffline.meadow.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

/**
 * A time to come when an app opens, whatever its limit holds back: from minute [from] of [day]
 * ("2026-10-14"), for [minutes] on the phone's clock, which is less than a day. In it the app can
 * have a time of its own, [totalMinutes] at most, and [breaks] of its own. Null holds nothing back.
 */
@Serializable
data class OpenTime(
    val day: String,
    val from: Int,
    val minutes: Int,
    val totalMinutes: Int? = null,
    val breaks: Breaks? = null,
) {
    /** The minute of the day that it ends at: 180 for 03:00, also on the next day. */
    val to: Int get() = (from + minutes) % TimeWindow.MINUTES_IN_DAY

    private val date: LocalDate get() = LocalDate.parse(day)

    fun startMillis(zone: ZoneId = ZoneId.systemDefault()): Long = TimeWindow.edge(date, from, zone).toInstant().toEpochMilli()

    fun endMillis(zone: ZoneId = ZoneId.systemDefault()): Long = TimeWindow.edge(date, from + minutes, zone).toInstant().toEpochMilli()

    /** Its minutes on the clock since 1970, to compare two of them. */
    private val span: LongRange
        get() = (date.toEpochDay() * TimeWindow.MINUTES_IN_DAY + from).let { it until it + minutes }

    fun overlaps(other: OpenTime): Boolean = span.first <= other.span.last && other.span.first <= span.last

    /** How many minutes it lets the app be used for on [on]: the part of it on that day, and no more than its own total. */
    fun minutesOn(on: LocalDate): Int {
        val start = on.toEpochDay() * TimeWindow.MINUTES_IN_DAY
        val part = minOf(span.last + 1, start + TimeWindow.MINUTES_IN_DAY) - maxOf(span.first, start)
        return minOf(part.coerceAtLeast(0L).toInt(), totalMinutes ?: Int.MAX_VALUE)
    }

    companion object {
        /** How many days ahead one can start; must match OPEN_AHEAD_DAYS in requests.ts. */
        const val DAYS_AHEAD = 7

        /** Stored fields as a time to come, or null when there is none. */
        fun fromFirestore(day: String?, from: Int?, minutes: Int?, totalMinutes: Int?, breaks: Breaks?): OpenTime? =
            if (day == null || Days.parse(day) == null || from == null || minutes == null) null else OpenTime(day, from, minutes, totalMinutes, breaks)
    }
}

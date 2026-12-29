package dev.pcoffline.meadow.ui.limits

import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val DAY = TimeWindow.MINUTES_IN_DAY

/** Most stretches of allowed hours a day can have; matches the backend's MAX_WINDOWS. */
const val MAX_WINDOWS = 8

/** The steps a drag can move in, in minutes. The shortest stretch is one step. */
val DRAG_STEPS = listOf(5, 10, 15, 30)

/** The step a drag moves in at first. */
const val DEFAULT_DRAG_STEP = 10

/** How tall one drag step is while an edit is under the finger, in dp: a finger can hit it. */
const val EDIT_STEP_DP = 14f

/** The day after [day] (1 = Monday … 7 = Sunday). */
internal fun nextDay(day: Int) = day % 7 + 1

/** The day before [day]. */
internal fun previousDay(day: Int) = (day + 5) % 7 + 1

/**
 * Allowed hours as the week card draws them: from [from] to [to] on [day], in minutes since that
 * day's midnight. A stretch stays within its day, so [to] is 1440 at most. Hours that go past
 * midnight are two stretches, one on each day.
 */
@Serializable
data class Stretch(val day: Int, val from: Int, val to: Int)

/** How a day's hours are set: allowed all day, its own stretches, or resting all day. */
enum class DayMode { ALL_DAY, HOURS, RESTING }

/**
 * A week's allowed hours, and the edits the week card makes to them. [schedule] null allows each
 * hour. A day that isn't listed allows all of it, and a day with no windows allows none of it.
 * Stored windows stay within a day: a stretch past midnight is stored as two windows, which this
 * joins again.
 */
object WeekPlan {

    fun modeOf(schedule: Schedule?, day: Int): DayMode {
        val windows = schedule?.days?.get(day) ?: return DayMode.ALL_DAY
        return when {
            windows.isEmpty() -> DayMode.RESTING
            Schedule.merge(windows) == listOf(TimeWindow.ALL_DAY) -> DayMode.ALL_DAY
            else -> DayMode.HOURS
        }
    }

    /** Each day's stretches, in order. A day that allows all of it, or none, has none. */
    fun stretches(schedule: Schedule?): List<Stretch> {
        if (schedule == null) return emptyList()
        return (1..7).flatMap { day -> stretchesOn(schedule, day) }
    }

    /** The stretches on [day]. Hours saved past midnight show as one stretch on each day. */
    fun stretchesOn(schedule: Schedule?, day: Int): List<Stretch> {
        if (schedule == null || modeOf(schedule, day) != DayMode.HOURS) return emptyList()
        return Schedule.merge(schedule.days[day].orEmpty()).map { Stretch(day, it.from, it.to) }
    }

    /**
     * [schedule] with a stretch from [from] to [to] on each of [days], within each day: [to] is
     * 24:00 at most. It changes no other day. The first stretch on a day that allowed all of it
     * sets that day's hours. Throws [TooManyStretches] when a day would have more than [MAX_WINDOWS].
     */
    fun add(schedule: Schedule?, days: Collection<Int>, from: Int, to: Int): Schedule? {
        require(from in 0 until DAY && to > from && to <= DAY) { "Bad stretch $from–$to" }
        val out = full(schedule).toMutableMap()
        for (day in days) out[day] = hoursOf(out[day]) + TimeWindow(from, to)
        return tidy(out)
    }

    /** [schedule] without [stretch]. */
    fun remove(schedule: Schedule?, stretch: Stretch): Schedule? {
        val out = full(schedule).toMutableMap()
        out[stretch.day] = out[stretch.day]?.let(Schedule::merge)?.filterNot { it.from == stretch.from && it.to == stretch.to }
        // A day left with no stretch allows all of it again, as a day where nothing was drawn.
        if (out[stretch.day]?.isEmpty() == true && schedule?.days?.get(stretch.day)?.isNotEmpty() == true) out[stretch.day] = null
        return tidy(out)
    }

    /** [schedule] with [old] drawn again as [days] from [from] to [to]. Throws [TooManyStretches] as [add]. */
    fun replace(schedule: Schedule?, old: Stretch, days: Collection<Int>, from: Int, to: Int): Schedule? =
        add(remove(schedule, old), days, from, to)

    /** [schedule] with [day] allowed all day, resting all day, or with [hours]. */
    fun setMode(schedule: Schedule?, day: Int, mode: DayMode, hours: List<TimeWindow> = emptyList()): Schedule? {
        val out = full(schedule).toMutableMap()
        out[day] = when (mode) {
            DayMode.ALL_DAY -> null
            DayMode.RESTING -> emptyList()
            DayMode.HOURS -> hours.ifEmpty { null }
        }
        return tidy(out)
    }

    /** [schedule] with [stretch] also on each of [days]. Throws [TooManyStretches] as [add]. */
    fun duplicate(schedule: Schedule?, stretch: Stretch, days: Collection<Int>): Schedule? =
        add(schedule, days - stretch.day, stretch.from, stretch.to)

    /** [schedule] with each of [days] set as [day] is: allowed all day, resting, or the same hours. */
    fun duplicateDay(schedule: Schedule?, day: Int, days: Collection<Int>): Schedule? {
        val out = full(schedule).toMutableMap()
        for (other in days - day) out[other] = out[day]
        return tidy(out)
    }

    /** Each listed day, or null for a day that allows all of it. */
    private fun full(schedule: Schedule?): Map<Int, List<TimeWindow>?> = (1..7).associateWith { schedule?.days?.get(it) }

    /** A day's windows to draw on: a day that allowed all of it starts with none. */
    private fun hoursOf(windows: List<TimeWindow>?): List<TimeWindow> =
        windows?.let(Schedule::merge)?.takeUnless { it == listOf(TimeWindow.ALL_DAY) }.orEmpty()

    /** Days merged; null when no day is listed, as a limit with no hours. Throws [TooManyStretches]. */
    private fun tidy(days: Map<Int, List<TimeWindow>?>): Schedule? {
        val listed = days.filterValues { it != null }.mapValues { (_, w) -> Schedule.merge(w!!) }
        if (listed.values.any { it.size > MAX_WINDOWS }) throw TooManyStretches()
        return if (listed.isEmpty()) null else Schedule(listed)
    }

    /** [minute] moved onto the nearest [step], from 0 to [max]. */
    fun snap(minute: Int, step: Int, max: Int = 2 * DAY): Int = ((minute + step / 2) / step * step).coerceIn(0, max)

    /**
     * How many steps an edge moves for a finger [dp] away from where its drag started: a step for
     * each 12dp near the start, faster further away (#246).
     */
    fun fineSteps(dp: Float): Int {
        val far = abs(dp)
        val steps = (far / 12f + (far / 80f).pow(2)).roundToInt()
        return if (dp < 0) -steps else steps
    }

    /** How many hours the grid shows while an edit is under the finger, for a grid [gridDp] tall: one step is [EDIT_STEP_DP]. */
    fun editingHours(step: Int, gridDp: Float): Float = gridDp / EDIT_STEP_DP * step / 60f

    /** The shortest length of a cap of [minutes] that a drag in steps of [step] can give: a step past its amount. */
    fun shortestCap(minutes: Int, step: Int): Int = (minutes / step + 1) * step

    /** How many hours the grid shows at once for [step]: a smaller step zooms in, so that it shows. */
    fun hoursOnScreen(step: Int): Int = when {
        step <= 5 -> 6
        step <= 10 -> 12
        step <= 15 -> 18
        else -> 24
    }

    /**
     * A cap's parts as the week card draws them on [day]: its own hours, and the early hours of a
     * cap past midnight from the day before.
     */
    fun capPartsOn(caps: List<TimeCap>, day: Int): List<Pair<TimeCap, IntRange>> = caps.flatMap { cap ->
        buildList {
            if (day in cap.days) add(cap to (cap.from until minOf(cap.to, DAY)))
            if (cap.pastMidnight && previousDay(day) in cap.days) add(cap to (0 until cap.to - DAY))
        }
    }
}

/**
 * A part of a cap on one day, as the week card draws it: from [from] to [to], over allowed hours
 * or not ([allowed]). Only the cap's own ends have an edge at the [top] or the [bottom].
 */
data class CapSegment(val from: Int, val to: Int, val allowed: Boolean, val top: Boolean, val bottom: Boolean)

/**
 * [cap]'s parts on [day], each cut where the day's allowed hours start or end (#241). A day allowed
 * all day is allowed from 00:00 to 24:00; a resting day has no allowed hours. The early hours of a
 * cap past midnight from the day before are a part too.
 */
fun capSegments(schedule: Schedule?, cap: TimeCap, day: Int): List<CapSegment> {
    val allowed = when (WeekPlan.modeOf(schedule, day)) {
        DayMode.ALL_DAY -> listOf(TimeWindow(0, DAY))
        DayMode.RESTING -> emptyList()
        DayMode.HOURS -> Schedule.merge(schedule!!.days[day].orEmpty())
    }
    // Each part: from, to, whether it starts the cap, whether it ends it.
    val parts = buildList {
        if (day in cap.days) add(listOf(cap.from, minOf(cap.to, DAY), 1, if (cap.pastMidnight) 0 else 1))
        if (cap.pastMidnight && previousDay(day) in cap.days) add(listOf(0, cap.to - DAY, 0, 1))
    }
    return parts.flatMap { (from, to, top, bottom) ->
        val cuts = (listOf(from, to) + allowed.flatMap { listOf(it.from, it.to) }.filter { it in (from + 1) until to }).distinct().sorted()
        cuts.zipWithNext().map { (a, b) ->
            val middle = (a + b) / 2.0
            CapSegment(a, b, allowed.any { middle >= it.from && middle < it.to }, top = top == 1 && a == from, bottom = bottom == 1 && b == to)
        }
    }
}

/**
 * What a tap picks from [under] the finger, in order, when [picked] is picked now: the one after
 * it, or the first when it isn't under the finger, or nothing after the last.
 */
fun <T> nextPick(under: List<T>, picked: T?): T? {
    val at = under.indexOf(picked)
    return if (at < 0) under.firstOrNull() else under.getOrNull(at + 1)
}

/** A day would have more than [MAX_WINDOWS] stretches. */
class TooManyStretches : IllegalStateException("A day can have up to $MAX_WINDOWS stretches.")

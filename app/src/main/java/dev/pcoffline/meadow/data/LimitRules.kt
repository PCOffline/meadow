package dev.pcoffline.meadow.data

import kotlinx.serialization.Serializable

/**
 * At most [minutes] of use between [from] and [to] (minutes since midnight) on each of [days]
 * (1 = Monday), on top of the daily limit: "up to 30 minutes between 10:00 and 16:00 on
 * weekdays". A cap past midnight ends on the next day: 22:00–02:00 is from 1320 to 1560, one cap
 * with one amount. Must match Cap in the backend's schedule.ts.
 */
@Serializable
data class TimeCap(val days: List<Int>, val from: Int, val to: Int, val minutes: Int) {
    init {
        require(days.isNotEmpty() && days.all { it in 1..7 }) { "Bad days $days" }
        require(from in 0 until TimeWindow.MINUTES_IN_DAY && to > from && to <= from + TimeWindow.MINUTES_IN_DAY) { "Bad window $from–$to" }
        require(minutes in 1 until to - from) { "Bad cap $minutes in $from–$to" }
    }

    /** Ends on the day after it starts. */
    val pastMidnight: Boolean get() = to > TimeWindow.MINUTES_IN_DAY

    /**
     * How many days back this cap's hours started, when they are on at [minute] of [dayOfWeek]:
     * 0 when they started that day, 1 when they started the day before and go past midnight.
     * Null when they are off.
     */
    fun startedDaysBack(dayOfWeek: Int, minute: Int): Int? = when {
        dayOfWeek in days && minute >= from && minute < to -> 0
        pastMidnight && (dayOfWeek + 5) % 7 + 1 in days && minute < to - TimeWindow.MINUTES_IN_DAY -> 1
        else -> null
    }

    fun toFirestore(): Map<String, Any> = mapOf("days" to days.distinct().sorted(), "from" to from, "to" to to, "minutes" to minutes)

    companion object {
        /** Most caps one limit can have; matches the backend and the rules. */
        const val MAX = 6

        /** Reads the list written by [toFirestore]; anything malformed is skipped. */
        fun listFromFirestore(raw: Any?): List<TimeCap> = (raw as? List<*>).orEmpty().mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val days = (m["days"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }?.distinct()?.sorted() ?: return@mapNotNull null
            val from = (m["from"] as? Number)?.toInt() ?: return@mapNotNull null
            val to = (m["to"] as? Number)?.toInt() ?: return@mapNotNull null
            val minutes = (m["minutes"] as? Number)?.toInt() ?: return@mapNotNull null
            runCatching { TimeCap(days, from, to, minutes) }.getOrNull()
        }.take(MAX)
    }
}

/** Days with their own daily limit, as stored: "6" to 120 is two hours on Saturdays. */
object DayMinutes {
    fun toFirestore(days: Map<Int, Int>): Map<String, Int> = days.toSortedMap().mapKeys { it.key.toString() }

    /** Anything malformed is skipped. */
    fun fromFirestore(raw: Any?): Map<Int, Int> = (raw as? Map<*, *>).orEmpty().entries.mapNotNull { (k, v) ->
        val day = (k as? String)?.toIntOrNull()?.takeIf { it in 1..7 } ?: return@mapNotNull null
        val minutes = (v as? Number)?.toInt()?.takeIf { it in 0..TimeWindow.MINUTES_IN_DAY } ?: return@mapNotNull null
        day to minutes
    }.toMap()
}

/** The daily limit on [dayOfWeek] (1 = Monday): that day's own, or the everyday one. 0 is none. */
fun AppLimit.dailyMinutesOn(dayOfWeek: Int): Int = dayMinutes[dayOfWeek] ?: dailyMinutes

/** Whether anything at all is held back. A day with "no limit" of its own holds nothing back. */
val AppLimit.holdsBack: Boolean
    get() = dailyMinutes > 0 || weeklyMinutes > 0 || schedule != null || dayMinutes.values.any { it > 0 } || caps.isNotEmpty() ||
        breaks != null

/**
 * Breaks (#215): after [afterMinutes] of use in a row, the app rests for [restMinutes]. Times away
 * of [GAP_MINUTES] or less don't end a use, so a break lasts longer than that. The same ranges as
 * the backend's and the security rules'.
 */
@Serializable
data class Breaks(val afterMinutes: Int, val restMinutes: Int) {
    init {
        require(afterMinutes in AFTER_RANGE) { "A break comes after 1m to 4h" }
        require(restMinutes in REST_RANGE) { "A break lasts 6m to 8h" }
    }

    /** Whether these breaks hold back no less than [old]: as early and as long, or more so. */
    fun atLeastAsStrictAs(old: Breaks): Boolean = afterMinutes <= old.afterMinutes && restMinutes >= old.restMinutes

    fun toFirestore(): Map<String, Int> = mapOf("breakAfterMinutes" to afterMinutes, "breakMinutes" to restMinutes)

    companion object {
        /** Times away of up to this long go on with the same use. */
        const val GAP_MINUTES = 5
        val AFTER_RANGE = 1..240
        val REST_RANGE = (GAP_MINUTES + 1)..480
        const val DEFAULT_AFTER = 30
        const val DEFAULT_REST = 60

        /**
         * How far before midnight today's breaks can start to count: the longest use in a row, then
         * the longest break, and an hour for the short times away.
         */
        val LOOKBACK_MS = (AFTER_RANGE.last + REST_RANGE.last + 60) * 60_000L

        /** Both stored fields, as Firestore holds them, or null: anything malformed is no breaks. */
        fun fromFirestore(after: Any?, rest: Any?): Breaks? {
            val a = (after as? Number)?.toInt() ?: return null
            val r = (rest as? Number)?.toInt() ?: return null
            return if (a in AFTER_RANGE && r in REST_RANGE) Breaks(a, r) else null
        }
    }
}

/** What only the backend can compare, so with Bumblebees a change to any of it goes through it. */
fun AppLimit.sameUncomparable(other: AppLimit): Boolean =
    schedule == other.schedule && dayMinutes == other.dayMinutes && caps == other.caps

object LimitRules {
    /**
     * Whether a change from [old] to [new], which isn't looser, goes through the backend when the
     * person has Bumblebees. The rules compare only the everyday limit, not the days' own.
     */
    fun needsBackend(old: AppLimit, new: AppLimit): Boolean =
        !old.sameUncomparable(new) || !stricter(old.dailyMinutes, new.dailyMinutes)

    /** 0 means no limit, so anything is at least as strict as 0. */
    private fun stricter(old: Int, new: Int) = old == 0 || (new in 1..old)

    /**
     * Whether [new] still holds back no less than [cap] did on [day]. A daily limit starts again at
     * midnight, so it can't stand in for a cap that goes past it.
     */
    private fun capKept(cap: TimeCap, day: Int, new: AppLimit): Boolean {
        val daily = new.dailyMinutesOn(day)
        if (!cap.pastMidnight && daily in 1..cap.minutes) return true
        return new.caps.any { day in it.days && it.from <= cap.from && cap.to <= it.to && it.minutes <= cap.minutes }
    }

    /** Whether [new] lets anything through that [old] held back. Must match isLimitStricter in the backend. */
    fun isLooser(old: AppLimit, new: AppLimit): Boolean =
        (1..7).any { !stricter(old.dailyMinutesOn(it), new.dailyMinutesOn(it)) } ||
            !stricter(old.weeklyMinutes, new.weeklyMinutes) ||
            !Schedule.isStricter(old.schedule, new.schedule) ||
            old.caps.any { cap -> cap.days.any { !capKept(cap, it, new) } } ||
            old.breaks != null && new.breaks?.atLeastAsStrictAs(old.breaks) != true
}

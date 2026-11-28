package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.usage.Visit

/** Where an app stands with its breaks (#215) at one time. */
data class BreakState(
    /** Time left before a break: of the use in a row, or of extra time during a break. */
    val leftMs: Long,
    /** When the break going on ends; 0 when none is. */
    val breakUntil: Long,
    /** The use in a row so far; 0 between uses and during a break. */
    val usedInRowMs: Long,
    /** When that use started; 0 between uses and during a break. */
    val useStartedAt: Long = 0L,
)

/**
 * Breaks as a pure clock over an app's visits (#215).
 *
 * - A use goes on through times away of up to [Breaks.GAP_MINUTES]. A longer time away ends it,
 *   and the next use starts from zero.
 * - When a use reaches [Breaks.afterMinutes], a break of [Breaks.restMinutes] starts when the person
 *   leaves the app. During it, the app rests: a try to open it is not a use.
 * - Extra time granted during a break opens the app at once. Used, a new break starts when it is
 *   used up or the person leaves (more than [Breaks.GAP_MINUTES] away). Not used before the break
 *   ends, it is gone, and the break ends when it would have.
 */
object BreakClock {
    private const val MINUTE = 60_000L
    const val GAP_MS = Breaks.GAP_MINUTES * MINUTE

    private enum class Mode { USING, BREAK, EXTRA }

    /**
     * The state at [now], from [visits] in order of time and [grants]: each extra time granted, as
     * when it was granted and how long it is (epoch millis, millis).
     */
    fun state(breaks: Breaks, visits: List<Visit>, grants: List<Pair<Long, Long>>, now: Long): BreakState {
        val after = breaks.afterMinutes * MINUTE
        val rest = breaks.restMinutes * MINUTE
        var mode = Mode.USING
        var used = 0L
        var useStart = 0L
        var lastEnd = Long.MIN_VALUE
        var breakFrom = 0L
        var until = 0L
        var extra = 0L
        val pending = grants.filter { it.first <= now }.sortedBy { it.first }
        var next = 0

        fun startBreak(at: Long) {
            mode = Mode.BREAK
            breakFrom = at
            until = at + rest
            extra = 0L
            used = 0L
        }

        // What time alone changes, at [t]: a break ends, a time away ends a use or extra time.
        fun pass(t: Long) {
            if (mode == Mode.EXTRA && t - lastEnd > GAP_MS) startBreak(lastEnd)
            if (mode == Mode.BREAK && t >= until) {
                mode = Mode.USING
                used = 0L
                extra = 0L
                lastEnd = Long.MIN_VALUE
            }
            if (mode == Mode.USING && lastEnd != Long.MIN_VALUE && t - lastEnd > GAP_MS) used = 0L
        }

        fun advance(t: Long) {
            while (next < pending.size && pending[next].first <= t) {
                val (at, ms) = pending[next++]
                pass(at)
                // Only extra time granted during a break opens it.
                if ((mode == Mode.BREAK && at >= breakFrom) || mode == Mode.EXTRA) extra += ms
            }
            pass(t)
        }

        for (v in visits) {
            if (v.start >= now) break
            val end = minOf(v.end, now)
            if (end <= v.start) continue
            advance(v.start)
            if (mode == Mode.BREAK) {
                // Resting: a try to open the app is not a use.
                if (extra <= 0L) continue
                mode = Mode.EXTRA
            }
            val length = end - v.start
            when (mode) {
                Mode.EXTRA -> {
                    extra -= length
                    lastEnd = end
                    if (extra <= 0L) startBreak(end)
                }
                else -> {
                    if (used == 0L) useStart = v.start
                    if (length >= after - used) startBreak(end) else used += length
                    lastEnd = end
                }
            }
        }
        advance(now)
        return when (mode) {
            Mode.USING -> BreakState(leftMs = after - used, breakUntil = 0L, usedInRowMs = used, useStartedAt = if (used > 0L) useStart else 0L)
            Mode.BREAK -> BreakState(leftMs = extra.coerceAtLeast(0L), breakUntil = until, usedInRowMs = 0L)
            Mode.EXTRA -> BreakState(leftMs = extra.coerceAtLeast(0L), breakUntil = 0L, usedInRowMs = 0L)
        }
    }
}

package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.usage.Visit
import org.junit.Assert.assertEquals
import org.junit.Test

/** Breaks (#215): use in a row, times away, the break and extra time during it. */
class BreakClockTest {
    private val breaks = Breaks(afterMinutes = 30, restMinutes = 60)
    private val min = 60_000L

    /** A visit from minute [from] to minute [to]. */
    private fun v(from: Int, to: Int) = Visit(from * min, to * min)

    private fun at(minute: Int, vararg visits: Visit, grants: List<Pair<Long, Long>> = emptyList()) =
        BreakClock.state(breaks, visits.toList(), grants, minute * min)

    @Test
    fun `use goes on through times away of up to 5 minutes`() {
        // 10m, 2m away, 10m: 20m in a row.
        val state = at(23, v(0, 10), v(12, 22))
        assertEquals(20 * min, state.usedInRowMs)
        assertEquals(10 * min, state.leftMs)
        assertEquals(0L, state.breakUntil)
        // Exactly 5 minutes away still goes on.
        assertEquals(20 * min, at(26, v(0, 10), v(15, 25)).usedInRowMs)
    }

    @Test
    fun `more than 5 minutes away ends the use, and the next starts from zero`() {
        // 25m, 6m away, then 10m: only the 10m count.
        assertEquals(10 * min, at(41, v(0, 25), v(31, 41)).usedInRowMs)
        // Nothing for 6 minutes after the last use: the next use starts fresh.
        assertEquals(30 * min, at(32, v(0, 25)).leftMs)
    }

    @Test
    fun `a use that reaches the time starts a break when the person leaves`() {
        // 30m on, left at 32 (Meadow covers the app a moment late): the break ends at 92.
        val state = at(40, v(0, 32))
        assertEquals(0L, state.leftMs)
        assertEquals(92 * min, state.breakUntil)
        // Still on screen at 30: the break counts from now.
        assertEquals(90 * min, at(30, v(0, 30)).breakUntil)
    }

    @Test
    fun `during a break, a try to open the app is not a use, and the break ends when it would`() {
        val tried = Visit(50 * min, 50 * min + 2_000)
        val state = at(60, v(0, 30), tried)
        assertEquals(90 * min, state.breakUntil)
        assertEquals(0L, state.leftMs)
        // After the break, a fresh 30 minutes.
        val after = at(95, v(0, 30), tried)
        assertEquals(0L, after.breakUntil)
        assertEquals(30 * min, after.leftMs)
    }

    @Test
    fun `extra time during a break opens the app, and once used a new break starts when the person leaves`() {
        val grant = listOf(40 * min to 10 * min)
        // Granted at 40: 10m to use now.
        assertEquals(10 * min, at(41, v(0, 30), grants = grant).leftMs)
        // Using it, 4 minutes in: 6m left.
        assertEquals(6 * min, at(49, v(0, 30), v(45, 49), grants = grant).leftMs)
        // All 10m used, 45 to 55: a new break from 55 to 115.
        val used = at(60, v(0, 30), v(45, 55), grants = grant)
        assertEquals(115 * min, used.breakUntil)
        assertEquals(0L, used.leftMs)
        // 4m used, then away for more than 5 minutes: the new break starts at 49.
        val left = at(60, v(0, 30), v(45, 49), grants = grant)
        assertEquals(109 * min, left.breakUntil)
        assertEquals(0L, left.leftMs)
    }

    @Test
    fun `extra time not used before the break ends is gone, and the break ends when it would have`() {
        val state = at(95, v(0, 30), grants = listOf(40 * min to 10 * min))
        assertEquals(0L, state.breakUntil)
        assertEquals(30 * min, state.leftMs)
    }

    @Test
    fun `extra time granted before the break doesn't open it`() {
        val state = at(40, v(0, 30), grants = listOf(10 * min to 10 * min))
        assertEquals(90 * min, state.breakUntil)
        assertEquals(0L, state.leftMs)
    }

    @Test
    fun `visits after now and grants not yet made don't count`() {
        val state = at(10, v(0, 10), v(20, 40), grants = listOf(50 * min to 10 * min))
        assertEquals(10 * min, state.usedInRowMs)
    }

    @Test
    fun `more extra time asked while using extra time adds to it, and empty visits count for nothing`() {
        val grants = listOf(40 * min to 5 * min, 46 * min to 5 * min)
        // 5m granted at 40, used from 45; 5m more at 46: 8m left at 47.
        assertEquals(8 * min, at(47, v(0, 30), v(45, 47), grants = grants).leftMs)
        // A visit that starts and ends at once, or after now, is nothing.
        assertEquals(30 * min, at(10, Visit(5 * min, 5 * min)).leftMs)
        assertEquals(0L, at(10, Visit(5 * min, 5 * min)).useStartedAt)
        assertEquals("away 7 minutes, and the visit after now is nothing", 0L, at(12, v(0, 5), v(20, 30)).usedInRowMs)
    }

    @Test
    fun `a use's start is where it began after the last time away`() {
        assertEquals(12 * min, at(25, v(0, 5), v(12, 20)).useStartedAt)
        assertEquals(0L, at(40, v(0, 30)).useStartedAt)
    }
}

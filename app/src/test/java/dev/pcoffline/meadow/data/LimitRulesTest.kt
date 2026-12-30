package dev.pcoffline.meadow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Must agree with isLimitStricter in the backend's schedule.test.ts. */
class LimitRulesTest {
    private val weekdays = listOf(1, 2, 3, 4, 5)
    private val cap = TimeCap(weekdays, 600, 960, 30)

    private fun limit(daily: Int, dayMinutes: Map<Int, Int> = emptyMap(), caps: List<TimeCap> = emptyList()) =
        AppLimit("app", "App", daily, 0, dayMinutes = dayMinutes, caps = caps)

    @Test
    fun `a day's own limit replaces the everyday one, lower is stricter, higher or none is looser`() {
        assertFalse(LimitRules.isLooser(limit(30), limit(30, mapOf(6 to 20))))
        assertTrue(LimitRules.isLooser(limit(30), limit(30, mapOf(6 to 120))))
        assertTrue(LimitRules.isLooser(limit(30), limit(30, mapOf(6 to 0))))
        assertFalse(LimitRules.isLooser(limit(30, mapOf(6 to 120)), limit(30)))
        assertTrue(LimitRules.isLooser(limit(30, mapOf(6 to 20)), limit(30)))
        assertFalse(LimitRules.isLooser(limit(0, mapOf(1 to 60)), limit(45)))
        assertEquals(120, limit(30, mapOf(6 to 120)).dailyMinutesOn(6))
        assertEquals(30, limit(30, mapOf(6 to 120)).dailyMinutesOn(5))
    }

    @Test
    fun `a cap is kept by a tighter cap over at least its hours, or a daily limit no longer than it`() {
        assertFalse(LimitRules.isLooser(limit(60), limit(60, caps = listOf(cap))))
        assertTrue(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60)))
        assertFalse(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(minutes = 20)))))
        assertTrue(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(minutes = 45)))))
        assertFalse(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(from = 540, to = 1020)))))
        assertTrue(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(from = 660)))))
        assertTrue(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(days = listOf(1, 2, 3))))))
        assertFalse(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(25)))
        assertFalse(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, weekdays.associateWith { 30 })))
    }

    @Test
    fun `a daily limit can't stand in for a cap past midnight, as it starts again at midnight`() {
        val night = TimeCap(listOf(5, 6), 1320, 1560, 30)
        assertTrue(LimitRules.isLooser(limit(0, caps = listOf(night)), limit(0, mapOf(5 to 30, 6 to 30))))
        assertTrue(LimitRules.isLooser(limit(0, caps = listOf(night)), limit(30)))
        assertFalse(LimitRules.isLooser(limit(0, caps = listOf(night)), limit(30, caps = listOf(night))))
        assertFalse(LimitRules.isLooser(limit(0, caps = listOf(night.copy(to = 1440))), limit(30)))
    }

    @Test
    fun `a higher everyday limit that no day uses goes through the backend`() {
        val eachDay = (1..7).associateWith { 20 }
        assertFalse(LimitRules.isLooser(limit(30, eachDay), limit(60, eachDay)))
        assertTrue(LimitRules.needsBackend(limit(30, eachDay), limit(60, eachDay)))
        assertTrue(LimitRules.needsBackend(limit(30, eachDay), limit(0, eachDay)))
        assertFalse(LimitRules.needsBackend(limit(30, eachDay), limit(20, eachDay)))
        assertTrue(LimitRules.needsBackend(limit(30), limit(30, caps = listOf(cap))))
    }

    @Test
    fun `only hours, days' own limits and caps need the backend to compare`() {
        assertTrue(limit(30, mapOf(6 to 60), listOf(cap)).sameUncomparable(limit(20, mapOf(6 to 60), listOf(cap))))
        assertFalse(limit(30, mapOf(6 to 60)).sameUncomparable(limit(30, mapOf(6 to 50))))
        assertFalse(limit(30).sameUncomparable(limit(30, caps = listOf(cap))))
    }

    @Test
    fun `a day without a limit of its own holds nothing back`() {
        assertFalse(limit(0, mapOf(6 to 0)).holdsBack)
        assertTrue(limit(0, mapOf(6 to 10)).holdsBack)
        assertTrue(limit(0, caps = listOf(cap)).holdsBack)
        assertFalse(limit(0).holdsBack)
    }

    @Test
    fun `caps and days are stored as the backend expects, and anything malformed is skipped`() {
        assertEquals(mapOf("days" to weekdays, "from" to 600, "to" to 960, "minutes" to 30), TimeCap(listOf(5, 4, 3, 2, 1, 1), 600, 960, 30).toFirestore())
        val raw = listOf(
            mapOf("days" to listOf(5L, 1L, 2L, 3L, 4L), "from" to 600L, "to" to 960L, "minutes" to 30L),
            mapOf("days" to listOf(1L), "from" to 600L, "to" to 600L, "minutes" to 30L),
            mapOf("days" to listOf(9L), "from" to 600L, "to" to 960L, "minutes" to 30L),
            mapOf("days" to listOf(1L), "from" to 600L, "to" to 660L, "minutes" to 60L),
            "nonsense",
        )
        assertEquals(listOf(cap), TimeCap.listFromFirestore(raw))
        assertEquals(emptyList<TimeCap>(), TimeCap.listFromFirestore(null))
        assertEquals(mapOf("6" to 120, "7" to 60), DayMinutes.toFirestore(mapOf(7 to 60, 6 to 120)))
        assertEquals(mapOf(6 to 120), DayMinutes.fromFirestore(mapOf("6" to 120L, "9" to 30L, "1" to -5L, "x" to 1L, "2" to "lots")))
        assertEquals(emptyMap<Int, Int>(), DayMinutes.fromFirestore(null))
    }

    @Test
    fun `a cap past midnight is on until its end the next day`() {
        // Fridays, 22:00 to 02:00.
        val cap = TimeCap(listOf(5), 22 * 60, 26 * 60, 30)
        assertTrue(cap.pastMidnight)
        assertEquals(0, cap.startedDaysBack(5, 22 * 60))
        assertEquals(0, cap.startedDaysBack(5, 23 * 60 + 59))
        assertEquals(1, cap.startedDaysBack(6, 0))
        assertEquals(1, cap.startedDaysBack(6, 60 + 59))
        assertNull(cap.startedDaysBack(6, 2 * 60))
        assertNull(cap.startedDaysBack(5, 21 * 60 + 59))
        assertNull("Friday's early hours belong to Thursday, which has no cap", cap.startedDaysBack(5, 60))
        // Sundays into Mondays wrap round the week.
        assertEquals(1, TimeCap(listOf(7), 23 * 60, 25 * 60, 30).startedDaysBack(1, 30))
        assertFalse(TimeCap(listOf(1), 600, 960, 30).pastMidnight)
        assertNull(TimeCap(listOf(1), 600, 960, 30).startedDaysBack(2, 30))
    }

    @Test
    fun `a cap with bad days, hours or minutes can't be made`() {
        val bad = listOf(
            { TimeCap(emptyList(), 600, 960, 30) },
            { TimeCap(listOf(0), 600, 960, 30) },
            { TimeCap(weekdays, -1, 960, 30) },
            { TimeCap(weekdays, 1440, 1500, 30) },
            { TimeCap(weekdays, 600, 0, 30) },
            { TimeCap(weekdays, 600, 2041, 30) },
            { TimeCap(weekdays, 960, 600, 30) },
            { TimeCap(weekdays, 600, 960, 0) },
            { TimeCap(weekdays, 600, 960, 360) },
        )
        bad.forEach { make -> assertTrue(runCatching { make() }.isFailure) }
        assertEquals(1440, TimeCap(weekdays, 0, 1440, 30).to)
        assertEquals(2040, TimeCap(weekdays, 600, 2040, 30).to)
    }

    @Test
    fun `a stored cap missing any part is skipped, and only the most a limit can have are kept`() {
        val raw = listOf(
            mapOf("from" to 600L, "to" to 960L, "minutes" to 30L),
            mapOf("days" to "weekdays", "from" to 600L, "to" to 960L, "minutes" to 30L),
            mapOf("days" to listOf("x", 1L), "to" to 960L, "minutes" to 30L),
            mapOf("days" to listOf(1L), "from" to 600L, "minutes" to 30L),
            mapOf("days" to listOf(1L), "from" to 600L, "to" to 960L),
            mapOf("days" to listOf(1L), "from" to "ten", "to" to 960L, "minutes" to 30L),
        )
        assertEquals(emptyList<TimeCap>(), TimeCap.listFromFirestore(raw))
        assertEquals(emptyList<TimeCap>(), TimeCap.listFromFirestore("nonsense"))
        val many = (1..8).map { mapOf("days" to listOf(1L), "from" to 600L + it, "to" to 960L, "minutes" to 30L) }
        assertEquals(TimeCap.MAX, TimeCap.listFromFirestore(many).size)
        assertEquals(emptyMap<Int, Int>(), DayMinutes.fromFirestore(mapOf(1 to 30L, "3" to 2000L)))
    }

    @Test
    fun `a week's limit or allowed hours alone hold back, and each part counts as a difference`() {
        assertTrue(AppLimit("app", "App", 0, 120).holdsBack)
        assertTrue(AppLimit("app", "App", 0, 0, Schedule.everyDay(TimeWindow(600, 960))).holdsBack)
        val hours = AppLimit("app", "App", 30, 0, Schedule.everyDay(TimeWindow(600, 960)))
        assertFalse(hours.sameUncomparable(limit(30)))
        assertFalse(limit(30, caps = listOf(cap)).sameUncomparable(limit(30, caps = listOf(cap.copy(minutes = 20)))))
        assertTrue(LimitRules.isLooser(AppLimit("app", "App", 30, 60), AppLimit("app", "App", 30, 120)))
        assertTrue(LimitRules.isLooser(hours, limit(30)))
        // A cap kept on some days but not on a day it no longer covers is looser.
        assertTrue(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, mapOf(1 to 20))))
        assertFalse(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(days = listOf(1, 2, 3, 4, 5, 6))))))
        assertTrue(LimitRules.isLooser(limit(60, caps = listOf(cap)), limit(60, caps = listOf(cap.copy(to = 900)))))
    }

    @Test
    fun `breaks earlier or longer are stricter, later, shorter or none are looser`() {
        val base = limit(30)
        fun breaks(after: Int, rest: Int) = base.copy(breaks = Breaks(after, rest))
        assertFalse("adding breaks is stricter", LimitRules.isLooser(base, breaks(30, 60)))
        assertFalse(LimitRules.isLooser(breaks(30, 60), breaks(20, 60)))
        assertFalse(LimitRules.isLooser(breaks(30, 60), breaks(30, 90)))
        assertTrue(LimitRules.isLooser(breaks(30, 60), breaks(45, 60)))
        assertTrue(LimitRules.isLooser(breaks(30, 60), breaks(30, 30)))
        assertTrue("no breaks is looser", LimitRules.isLooser(breaks(30, 60), base))
        assertTrue("breaks alone hold back", AppLimit("app", "App", 0, 0, breaks = Breaks(30, 60)).holdsBack)
    }

    @Test
    fun `breaks read from Firestore only as a pair in their ranges`() {
        assertEquals(Breaks(30, 60), Breaks.fromFirestore(30L, 60L))
        assertNull(Breaks.fromFirestore(30L, null))
        assertNull(Breaks.fromFirestore(null, 60L))
        assertNull("5 minutes away doesn't end a use", Breaks.fromFirestore(30L, 5L))
        assertNull(Breaks.fromFirestore(241L, 60L))
        assertNull(Breaks.fromFirestore("30", 60L))
        assertEquals(mapOf("breakAfterMinutes" to 30, "breakMinutes" to 60), Breaks(30, 60).toFirestore())
    }

    @Test
    fun `breaks out of their ranges can't be made`() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { Breaks(0, 60) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { Breaks(241, 60) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { Breaks(30, 5) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { Breaks(30, 481) }
        assertTrue(Breaks(30, 60).atLeastAsStrictAs(Breaks(30, 60)))
        assertFalse(Breaks(30, 30).atLeastAsStrictAs(Breaks(30, 60)))
    }
}

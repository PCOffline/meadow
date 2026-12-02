package dev.pcoffline.meadow.ui.limits

import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WeekPlanTest {
    private fun w(from: Int, to: Int) = TimeWindow(from, to)
    private val weekdays = (1..5).toList()

    @Test
    fun `hours that end at midnight and start again at midnight are a stretch on each day`() {
        // Fri 22:00–24:00 and Sat 00:00–02:00, 06:00–22:00, saved before #247 as one stretch past midnight.
        val schedule = Schedule(mapOf(5 to listOf(w(600, 1080), w(1320, 1440)), 6 to listOf(w(0, 120), w(360, 1320))))
        assertEquals(
            listOf(Stretch(5, 600, 1080), Stretch(5, 1320, 1440), Stretch(6, 0, 120), Stretch(6, 360, 1320)),
            WeekPlan.stretches(schedule),
        )
        assertEquals(listOf(Stretch(6, 0, 120), Stretch(6, 360, 1320)), WeekPlan.stretchesOn(schedule, 6))
    }

    @Test
    fun `sunday's late hours and monday's early hours stay on their own days`() {
        val schedule = Schedule(mapOf(7 to listOf(w(1380, 1440)), 1 to listOf(w(0, 60))))
        assertEquals(listOf(Stretch(1, 0, 60), Stretch(7, 1380, 1440)), WeekPlan.stretches(schedule))
        // A day allowed all day has no stretch.
        val allDay = Schedule(mapOf(5 to listOf(w(0, 1440)), 6 to listOf(w(0, 120))))
        assertEquals(listOf(Stretch(6, 0, 120)), WeekPlan.stretches(allDay))
    }

    @Test
    fun `days are allowed all day, resting or set to hours`() {
        val schedule = Schedule(mapOf(1 to emptyList(), 2 to listOf(w(0, 1440)), 3 to listOf(w(600, 960))))
        assertEquals(DayMode.RESTING, WeekPlan.modeOf(schedule, 1))
        assertEquals(DayMode.ALL_DAY, WeekPlan.modeOf(schedule, 2))
        assertEquals(DayMode.HOURS, WeekPlan.modeOf(schedule, 3))
        assertEquals(DayMode.ALL_DAY, WeekPlan.modeOf(schedule, 4))
        assertEquals(DayMode.ALL_DAY, WeekPlan.modeOf(null, 4))
    }

    @Test
    fun `the first stretch on a day sets its hours, and days not drawn on stay allowed`() {
        val schedule = WeekPlan.add(null, weekdays, 600, 1080)!!
        weekdays.forEach { assertEquals(listOf(w(600, 1080)), schedule.days[it]) }
        assertNull(schedule.days[6])
        assertEquals(DayMode.ALL_DAY, WeekPlan.modeOf(schedule, 6))
    }

    @Test
    fun `a stretch stays within its day and never writes the next day`() {
        val friday = WeekPlan.add(Schedule(mapOf(6 to listOf(w(360, 1320)))), listOf(5), 1320, 1440)!!
        assertEquals(listOf(w(1320, 1440)), friday.days[5])
        assertEquals(listOf(w(360, 1320)), friday.days[6])
        assertThrows(IllegalArgumentException::class.java) { WeekPlan.add(null, listOf(5), 1320, 1560) }
    }

    @Test
    fun `stretches on one day that touch or overlap join`() {
        val schedule = WeekPlan.add(Schedule(mapOf(1 to listOf(w(600, 720)))), listOf(1), 720, 900)!!
        assertEquals(listOf(w(600, 900)), schedule.days[1])
    }

    @Test
    fun `a day takes up to eight stretches`() {
        var schedule: Schedule? = null
        repeat(MAX_WINDOWS) { schedule = WeekPlan.add(schedule, listOf(1), it * 120, it * 120 + 60) }
        assertEquals(MAX_WINDOWS, schedule!!.days[1]!!.size)
        assertThrows(TooManyStretches::class.java) { WeekPlan.add(schedule, listOf(1), 1380, 1430) }
    }

    @Test
    fun `removing a stretch takes it from its own day only, and a day left with none allows all of it`() {
        val schedule = Schedule(mapOf(5 to listOf(w(600, 1080), w(1320, 1440)), 6 to listOf(w(0, 120), w(360, 1320))))
        val after = WeekPlan.remove(WeekPlan.remove(schedule, Stretch(5, 1320, 1440)), Stretch(6, 0, 120))!!
        assertEquals(listOf(w(600, 1080)), after.days[5])
        assertEquals(listOf(w(360, 1320)), after.days[6])
        assertEquals(listOf(w(0, 120), w(360, 1320)), WeekPlan.remove(schedule, Stretch(5, 1320, 1440))!!.days[6])
        val fridayGone = WeekPlan.remove(after, Stretch(5, 600, 1080))!!
        assertNull(fridayGone.days[5])
        // With no stretch left in the week, the limit has no hours.
        assertNull(WeekPlan.remove(fridayGone, Stretch(6, 360, 1320)))
    }

    @Test
    fun `redrawing a stretch puts the new one in its place`() {
        val schedule = Schedule(mapOf(1 to listOf(w(600, 960))))
        val redrawn = WeekPlan.replace(schedule, Stretch(1, 600, 960), listOf(1, 2), 480, 720)!!
        assertEquals(listOf(w(480, 720)), redrawn.days[1])
        assertEquals(listOf(w(480, 720)), redrawn.days[2])
    }

    @Test
    fun `a whole day is allowed, rested or given hours with one tap`() {
        val schedule = Schedule(mapOf(6 to listOf(w(360, 1320))))
        assertEquals(emptyList<TimeWindow>(), WeekPlan.setMode(schedule, 6, DayMode.RESTING)!!.days[6])
        assertNull(WeekPlan.setMode(schedule, 6, DayMode.ALL_DAY))
        assertEquals(listOf(w(600, 960)), WeekPlan.setMode(schedule, 6, DayMode.HOURS, listOf(w(600, 960)))!!.days[6])
    }

    @Test
    fun `a stretch or a day is duplicated to other days`() {
        val schedule = Schedule(mapOf(1 to listOf(w(600, 960)), 2 to emptyList()))
        val stretch = WeekPlan.duplicate(schedule, Stretch(1, 600, 960), listOf(1, 3))!!
        assertEquals(listOf(w(600, 960)), stretch.days[3])
        val days = WeekPlan.duplicateDay(schedule, 2, listOf(4, 5))!!
        assertEquals(emptyList<TimeWindow>(), days.days[4])
        assertEquals(emptyList<TimeWindow>(), days.days[5])
        assertEquals(listOf(w(600, 960)), days.days[1])
    }

    @Test
    fun `a drag moves in steps, and the grid zooms in for small steps`() {
        assertEquals(600, WeekPlan.snap(604, 10))
        assertEquals(610, WeekPlan.snap(605, 10))
        assertEquals(615, WeekPlan.snap(613, 5))
        assertEquals(0, WeekPlan.snap(-20, 15))
        assertEquals(2880, WeekPlan.snap(3000, 15))
        // Each drag step zooms the grid (#248).
        assertEquals(6, WeekPlan.hoursOnScreen(5))
        assertEquals(12, WeekPlan.hoursOnScreen(10))
        assertEquals(18, WeekPlan.hoursOnScreen(15))
        assertEquals(24, WeekPlan.hoursOnScreen(30))
    }

    @Test
    fun `the hour labels are as far apart as fits, from each hour to each 12 hours`() {
        // The card's grid is 288dp high: the whole day has a label each 3 hours, 12 hours each 2.
        assertEquals(3, labelEvery(288.dp / 24))
        assertEquals(2, labelEvery(288.dp / 12))
        assertEquals(1, labelEvery(288.dp / 6))
        // The guide's lower grid: each 6 hours.
        assertEquals(6, labelEvery(216.dp / 24))
        // The small week on a limit card: 00, 12 and 24 only.
        assertEquals(12, labelEvery(96.dp / 24))
    }

    @Test
    fun `a cap past midnight shows on its own day and the next morning`() {
        val cap = TimeCap(listOf(5), 1320, 1560, 30)
        assertEquals(listOf(cap to (1320 until 1440)), WeekPlan.capPartsOn(listOf(cap), 5))
        assertEquals(listOf(cap to (0 until 120)), WeekPlan.capPartsOn(listOf(cap), 6))
        assertEquals(emptyList<Pair<TimeCap, IntRange>>(), WeekPlan.capPartsOn(listOf(cap), 7))
    }

    @Test
    fun `Hours with nothing to bring back leaves the day allowed all day, and resting days stay resting`() {
        val schedule = Schedule(mapOf(1 to emptyList(), 2 to listOf(w(600, 960))))
        assertNull(WeekPlan.setMode(schedule, 2, DayMode.HOURS, emptyList())!!.days[2])
        // Removing a stretch on another day leaves a resting day as it is.
        assertEquals(emptyList<TimeWindow>(), WeekPlan.remove(schedule, Stretch(2, 600, 960))!!.days[1])
        assertEquals(emptyList<Stretch>(), WeekPlan.stretchesOn(schedule, 1))
        assertEquals(emptyList<Stretch>(), WeekPlan.stretches(null))
    }

    @Test
    fun `a stretch to midnight leaves the resting day after it resting`() {
        val schedule = WeekPlan.add(Schedule(mapOf(6 to emptyList())), listOf(5), 1320, 1440)!!
        assertEquals(emptyList<TimeWindow>(), schedule.days[6])
        assertEquals(listOf(Stretch(5, 1320, 1440)), WeekPlan.stretches(schedule))
    }

    @Test
    fun `a cap's shortest length is the first step past its amount`() {
        assertEquals(45, WeekPlan.shortestCap(30, 15))
        assertEquals(30, WeekPlan.shortestCap(29, 15))
        assertEquals(35, WeekPlan.shortestCap(30, 5))
        assertEquals(60, WeekPlan.shortestCap(30, 30))
    }

    @Test
    fun `a cap on several days has handles on each day the grid shows, its end past midnight on the next day`() {
        val week = listOf(1, 2, 3, 4, 5, 6, 7)
        assertEquals(
            listOf(Handle(1, 840, true), Handle(1, 1320, false), Handle(3, 840, true), Handle(3, 1320, false)),
            handlesOf(Span(listOf(1, 3), 840, 1320, 30), week),
        )
        assertEquals(
            listOf(Handle(7, 1260, true), Handle(1, 60, false, nextDay = true)),
            handlesOf(Span(listOf(7), 1260, 1500, 30), week),
        )
        assertEquals(listOf(Handle(2, 600, true), Handle(2, 720, false)), handlesOf(spanOf(Picked.Hours(Stretch(2, 600, 720)), emptyList())!!, week))
        assertNull(spanOf(Picked.Cap(0), emptyList()))
        assertNull(spanOf(Picked.Day(1), emptyList()))
    }

    @Test
    fun `an edge moves a step for each 12dp near the start, and faster further away`() {
        assertEquals(0, WeekPlan.fineSteps(0f))
        assertEquals(0, WeekPlan.fineSteps(5f))
        assertEquals(1, WeekPlan.fineSteps(12f))
        assertEquals(-1, WeekPlan.fineSteps(-12f))
        // 80dp: 6.7 steps by distance, and one more for going far: 8.
        assertEquals(8, WeekPlan.fineSteps(80f))
        assertEquals(37, WeekPlan.fineSteps(288f))
        assertEquals(-37, WeekPlan.fineSteps(-288f))
    }

    @Test
    fun `while an edit is under the finger, one step is 14dp`() {
        // A grid 288dp tall: at 5m, 288 / 14 steps of 5 minutes, about 1.7 hours.
        assertEquals(288f / 14 * 5 / 60, WeekPlan.editingHours(5, 288f), 0.001f)
        assertEquals(288f / 14 * 30 / 60, WeekPlan.editingHours(30, 288f), 0.001f)
    }

    @Test
    fun `the grid's times follow the phone's 12- or 24-hour setting`() {
        assertEquals("08:55", gridClock(535, is24 = true))
        assertEquals("24:00", gridClock(1440, is24 = true))
        assertEquals("8:55 AM", gridClock(535, is24 = false))
        assertEquals("12:00 PM", gridClock(720, is24 = false))
        assertEquals("12:00 AM", gridClock(1440, is24 = false))
        assertEquals("08", axisLabel(8, whole = false, is24 = true))
        assertEquals("08:00", axisLabel(8, whole = true, is24 = true))
        assertEquals("8 PM", axisLabel(20, whole = true, is24 = false))
        assertEquals("12 AM", axisLabel(0, whole = false, is24 = false))
    }

    @Test
    fun `a cap fully inside allowed hours is one allowed part`() {
        val schedule = Schedule(mapOf(1 to listOf(w(600, 1320))))
        assertEquals(listOf(CapSegment(840, 1260, allowed = true, top = true, bottom = true)), capSegments(schedule, TimeCap(listOf(1), 840, 1260, 30), 1))
    }

    @Test
    fun `a cap across the edge of allowed hours is cut there, with its ends only at the cap's own ends`() {
        val schedule = Schedule(mapOf(1 to listOf(w(600, 1080))))
        assertEquals(
            listOf(CapSegment(960, 1080, allowed = true, top = true, bottom = false), CapSegment(1080, 1260, allowed = false, top = false, bottom = true)),
            capSegments(schedule, TimeCap(listOf(1), 960, 1260, 30), 1),
        )
    }

    @Test
    fun `a cap on a resting day is outside allowed hours, and on a day allowed all day inside them`() {
        val cap = TimeCap(listOf(1), 600, 900, 30)
        assertEquals(listOf(CapSegment(600, 900, allowed = false, top = true, bottom = true)), capSegments(Schedule(mapOf(1 to emptyList())), cap, 1))
        assertEquals(listOf(CapSegment(600, 900, allowed = true, top = true, bottom = true)), capSegments(null, cap, 1))
        assertEquals(emptyList<CapSegment>(), capSegments(null, cap, 2))
    }

    @Test
    fun `a cap past midnight has a part on the next day, cut at that day's allowed hours`() {
        val schedule = Schedule(mapOf(6 to listOf(w(0, 60), w(600, 1320))))
        val cap = TimeCap(listOf(5), 1320, 1560, 20)
        // Friday allows all of it: one part, open at the bottom where it goes on to Saturday.
        assertEquals(listOf(CapSegment(1320, 1440, allowed = true, top = true, bottom = false)), capSegments(schedule, cap, 5))
        assertEquals(
            listOf(CapSegment(0, 60, allowed = true, top = false, bottom = false), CapSegment(60, 120, allowed = false, top = false, bottom = true)),
            capSegments(schedule, cap, 6),
        )
    }

    @Test
    fun `a tap picks the next of what is under the finger, nothing after the last, and the first when the picked one isn't there`() {
        val under = listOf("hours", "cap 0", "cap 1")
        assertEquals("hours", nextPick(under, null))
        assertEquals("cap 0", nextPick(under, "hours"))
        assertEquals("cap 1", nextPick(under, "cap 0"))
        assertNull(nextPick(under, "cap 1"))
        assertEquals("hours", nextPick(under, "elsewhere"))
        assertNull(nextPick(emptyList<String>(), "hours"))
    }
}

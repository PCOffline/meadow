package dev.pcoffline.meadow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Must agree with schedule.ts in the backend. */
class ScheduleTest {
    /** 12 October 2026 is a Monday. */
    private fun monday(hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 10, 12, hour, minute, 0, 0, ZoneOffset.UTC)

    private val untilTen = Schedule.everyDay(TimeWindow(0, 22 * 60))

    private val berlin = ZoneId.of("Europe/Berlin")

    /** Clocks in Berlin went forward at 02:00 on Sunday 29 March 2026: there was no 02:00–03:00. */
    private fun springForward(hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 3, 29, hour, minute, 0, 0, berlin)

    /** Clocks in Berlin go back at 03:00 on Sunday 25 October 2026: 02:00–03:00 comes round twice. */
    private fun fallBack(hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 10, 25, hour, minute, 0, 0, berlin)

    @Test
    fun `allowed hours are checked against the time of day`() {
        assertTrue(untilTen.allows(monday(21, 59)))
        assertFalse(untilTen.allows(monday(22)))
        val officeHours = Schedule.everyDay(TimeWindow(10 * 60, 16 * 60))
        assertFalse(officeHours.allows(monday(9, 59)))
        assertTrue(officeHours.allows(monday(10)))
        assertFalse(officeHours.allows(monday(16)))
    }

    @Test
    fun `a day that isn't listed is open and a day with no hours is closed`() {
        val closedMondays = Schedule(mapOf(1 to emptyList()))
        assertFalse(closedMondays.allows(monday(12)))
        assertTrue(closedMondays.allows(monday(12).plusDays(1)))
        assertEquals(Duration.ofHours(12), closedMondays.untilChange(monday(12)))
    }

    @Test
    fun `the time until hours change follows them past midnight`() {
        assertEquals(Duration.ofHours(1), untilTen.untilChange(monday(21)))
        assertEquals(Duration.ofHours(1), untilTen.untilChange(monday(23)))
        val lateNights = Schedule.everyDay(TimeWindow(0, 60), TimeWindow(20 * 60, TimeWindow.MINUTES_IN_DAY))
        assertEquals(Duration.ofHours(2), lateNights.untilChange(monday(23)))
        assertNull(Schedule().untilChange(monday(12)))
    }

    @Test
    fun `hours stay closed from a time until they next open, and not at all when they are open`() {
        val twice = Schedule(mapOf(1 to listOf(TimeWindow(9 * 60, 14 * 60), TimeWindow(17 * 60, 22 * 60)), 2 to listOf(TimeWindow(8 * 60, 22 * 60))))
        assertEquals(Duration.ofHours(3), twice.closedFrom(monday(14)))
        assertEquals(Duration.ZERO, twice.closedFrom(monday(12)))
        assertEquals(Duration.ZERO, twice.closedFrom(monday(17)))
        assertEquals(Duration.ofHours(10), twice.closedFrom(monday(22)))
        assertNull(Schedule((1..7).associateWith { emptyList<TimeWindow>() }).closedFrom(monday(12)))
    }

    @Test
    fun `the time until hours change follows the clock on the days it changes`() {
        val officeHours = Schedule.everyDay(TimeWindow(10 * 60, 16 * 60))
        // A 23-hour day: an hour less to wait, but 21:00 is still an hour from 22:00.
        assertEquals(Duration.ofHours(1), untilTen.untilChange(springForward(21)))
        assertEquals(Duration.ofHours(9), officeHours.untilChange(springForward(0)))
        // A 25-hour day: an hour more to wait, but 21:00 is still an hour from 22:00.
        assertEquals(Duration.ofHours(1), untilTen.untilChange(fallBack(21)))
        assertEquals(Duration.ofHours(11), officeHours.untilChange(fallBack(0)))
    }

    @Test
    fun `hours ending in a skipped or repeated hour end when the clock first passes them`() {
        val untilHalfTwo = Schedule.everyDay(TimeWindow(0, 2 * 60 + 30))
        // 02:30 is skipped: the hours end when the clock jumps from 02:00 to 03:00.
        assertEquals(Duration.ofHours(1), untilHalfTwo.untilChange(springForward(1)))
        assertFalse(untilHalfTwo.allows(springForward(3)))
        // 02:30 comes twice: the hours end the first time, and again the second.
        assertEquals(Duration.ofMinutes(90), untilHalfTwo.untilChange(fallBack(1)))
        val repeated = fallBack(2, 15).withLaterOffsetAtOverlap()
        assertTrue(untilHalfTwo.allows(repeated))
        assertEquals(Duration.ofMinutes(15), untilHalfTwo.untilChange(repeated))
    }

    @Test
    fun `window edges are times on the clock`() {
        val fallBackDay = LocalDate.of(2026, 10, 25)
        assertEquals(fallBack(22), TimeWindow.edge(fallBackDay, 22 * 60, berlin))
        assertEquals(fallBack(2, 30), TimeWindow.edge(fallBackDay, 2 * 60 + 30, berlin))
        assertEquals(ZonedDateTime.of(2026, 10, 26, 0, 0, 0, 0, berlin), TimeWindow.edge(fallBackDay, TimeWindow.MINUTES_IN_DAY, berlin))
        val springForwardDay = LocalDate.of(2026, 3, 29)
        assertEquals(springForward(22), TimeWindow.edge(springForwardDay, 22 * 60, berlin))
        assertEquals(springForward(3), TimeWindow.edge(springForwardDay, 2 * 60 + 30, berlin))
    }

    @Test
    fun `fewer hours are stricter, more hours are looser`() {
        val office = Schedule.everyDay(TimeWindow(10 * 60, 16 * 60))
        assertTrue(Schedule.isStricter(null, office))
        assertFalse(Schedule.isStricter(office, null))
        assertTrue(Schedule.isStricter(office, Schedule.everyDay(TimeWindow(11 * 60, 15 * 60))))
        assertFalse(Schedule.isStricter(office, Schedule.everyDay(TimeWindow(9 * 60, 16 * 60))))
        assertTrue(Schedule.isStricter(office, Schedule(office.days + (6 to emptyList()))))
        assertTrue(Schedule.isStricter(office, office))
    }

    @Test
    fun `windows are merged and survive a round trip through Firestore`() {
        val raw = mapOf("1" to listOf(mapOf("from" to 600L, "to" to 700L), mapOf("from" to 650L, "to" to 960L)), "9" to emptyList<Any>())
        val schedule = Schedule.fromFirestore(raw)!!
        assertEquals(listOf(TimeWindow(600, 960)), schedule.windowsOn(1))
        assertEquals(listOf(TimeWindow.ALL_DAY), schedule.windowsOn(2))
        assertEquals(schedule, Schedule.fromFirestore(schedule.toFirestore()))
        assertNull(Schedule.fromFirestore(null))
    }

    @Test
    fun `a window must end after it starts`() {
        assertThrows(IllegalArgumentException::class.java) { TimeWindow(600, 600) }
        assertThrows(IllegalArgumentException::class.java) { TimeWindow(-1, 60) }
        assertThrows(IllegalArgumentException::class.java) { TimeWindow(0, 1441) }
    }

    @Test
    fun `stored hours that can't be read are skipped, and a day with only bad hours is closed`() {
        val raw = mapOf(
            "2" to listOf("junk", mapOf("to" to 60L), mapOf("from" to 0L), mapOf("from" to 600L, "to" to 500L), mapOf("from" to 60L, "to" to 120L)),
            "3" to "not a list",
            "x" to listOf(mapOf("from" to 0L, "to" to 60L)),
            "4" to listOf(mapOf("from" to 600L, "to" to 500L)),
        )
        val schedule = Schedule.fromFirestore(raw)!!
        assertEquals(listOf(TimeWindow(60, 120)), schedule.windowsOn(2))
        assertEquals(listOf(TimeWindow.ALL_DAY), schedule.windowsOn(3))
        assertEquals(emptyList<TimeWindow>(), schedule.windowsOn(4))
        assertNull(Schedule.fromFirestore("junk"))
    }

    @Test
    fun `a window covers another only when it holds all of it`() {
        val day = TimeWindow(480, 1200)
        assertTrue(day.covers(TimeWindow(600, 700)))
        assertTrue(day.covers(day))
        assertFalse(day.covers(TimeWindow(400, 700)))
        assertFalse(day.covers(TimeWindow(600, 1300)))
        assertThrows(IllegalArgumentException::class.java) { TimeWindow(1440, 1441) }
        assertThrows(IllegalArgumentException::class.java) { TimeWindow(0, 0) }
    }

    @Test
    fun `a cap needs days, hours of up to a day that end after they start, and fewer minutes than its hours`() {
        assertThrows(IllegalArgumentException::class.java) { TimeCap(emptyList(), 60, 120, 30) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(0), 60, 120, 30) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(8), 60, 120, 30) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(1), -1, 120, 30) }
        // A cap can go past midnight, but lasts a day at most, and starts before midnight.
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(1), 60, 1501, 30) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(1), 1440, 1500, 30) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(1), 120, 60, 30) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(1), 60, 120, 0) }
        assertThrows(IllegalArgumentException::class.java) { TimeCap(listOf(1), 60, 120, 60) }
        TimeCap(listOf(1, 7), 0, 1440, 1439)
        TimeCap(listOf(5), 1320, 1560, 30)
    }
}

package dev.pcoffline.meadow.ui.requests

import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.ui.limits.Boxes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the form for a time to come says, and what stops the ask. */
class LaterDraftTest {
    private val tuesdayEvening = ZonedDateTime.of(2026, 10, 13, 21, 40, 0, 0, ZoneId.of("Europe/Berlin"))
    private fun draft(from: String, to: String, daysAhead: Long = 1) = LaterDraft.starting(tuesdayEvening, is24 = true)
        .copy(day = tuesdayEvening.toLocalDate().plusDays(daysAhead))
        .withFrom(Boxes(from.substringBefore(":"), from.substringAfter(":"), false), is24 = true)
        .withTo(Boxes(to.substringBefore(":"), to.substringAfter(":"), false), is24 = true)

    private fun LaterDraft.stops(vararg approved: OpenTime) = problem(is24 = true, tuesdayEvening, approved.toList())

    @Test
    fun `it starts with an hour from the next full hour`() {
        assertEquals(OpenTime("2026-10-13", 22 * 60, 60), LaterDraft.starting(tuesdayEvening, is24 = true).open(is24 = true))
        // The hour after 23:40 is tomorrow's first.
        assertEquals(OpenTime("2026-10-14", 0, 60), LaterDraft.starting(tuesdayEvening.plusHours(2), is24 = false).open(is24 = false))
    }

    @Test
    fun `asked again, it keeps the hours and the rules, on the next day they can start`() {
        val asked = OpenTime("2026-10-10", 23 * 60, 120, 60, Breaks(30, 15))
        assertEquals(asked.copy(day = "2026-10-13"), LaterDraft.starting(tuesdayEvening, is24 = true, like = asked).open(is24 = true))
        assertEquals(asked.copy(day = "2026-10-14", from = 0), LaterDraft.starting(tuesdayEvening, is24 = true, like = asked.copy(from = 0)).open(is24 = true))
    }

    @Test
    fun `an end before the start is on the next day, and the same time is no time at all`() {
        assertEquals(120, draft("23:00", "01:00").open(is24 = true)!!.minutes)
        assertEquals(60, draft("23:00", "00:00").open(is24 = true)!!.minutes)
        assertNull(draft("23:00", "01:00").stops())
        assertEquals(LaterProblem.EMPTY, draft("23:00", "23:00").stops())
    }

    @Test
    fun `it must say real times that haven't started, when the app isn't open already`() {
        assertEquals(LaterProblem.NOT_A_TIME, draft("25:00", "03:00").stops())
        assertEquals(LaterProblem.NOT_A_TIME, draft("00:00", "").stops())
        assertEquals(LaterProblem.PASSED, draft("00:00", "03:00", daysAhead = 0).stops())
        assertEquals(LaterProblem.PASSED, draft("21:40", "23:00", daysAhead = 0).stops())
        assertNull(draft("00:00", "03:00").stops())
        assertEquals(LaterProblem.OPEN_THEN, draft("00:00", "03:00").stops(OpenTime("2026-10-14", 120, 120)))
        assertNull(draft("00:00", "03:00").stops(OpenTime("2026-10-14", 180, 120)))
    }

    @Test
    fun `its own total is shorter than it`() {
        assertEquals(LaterProblem.TOTAL_TOO_LONG, draft("00:00", "01:00").copy(totalMinutes = 60).stops())
        assertNull(draft("00:00", "01:00").copy(totalMinutes = 59).stops())
    }

    @Test
    fun `a wrong box keeps the last real time for the steps`() {
        assertEquals(0, draft("00:00", "03:00").withFrom(Boxes("9", "7x", false), is24 = true).lastFrom)
    }
}

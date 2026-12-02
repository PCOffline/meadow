package dev.pcoffline.meadow.ui.limits

import dev.pcoffline.meadow.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fine-tune's rules for where hours and caps end (#247). */
class FineTuneRulesTest {
    @Test
    fun `00 00 on the start day is midnight, and only the next day goes past it`() {
        assertEquals(1440, FineTuneRules.end(0, nextDay = false))
        assertEquals(1080, FineTuneRules.end(1080, nextDay = false))
        assertEquals(1500, FineTuneRules.end(60, nextDay = true))
    }

    @Test
    fun `hours end after they start, within their day`() {
        assertNull(FineTuneRules.problem(listOf(1), 600, 1440, null))
        assertEquals(R.string.schedule_bad_window, FineTuneRules.problem(listOf(1), 600, 540, null))
        assertEquals(R.string.schedule_bad_window, FineTuneRules.problem(listOf(1), 600, 600, null))
        assertEquals(R.string.fine_tune_pick_day, FineTuneRules.problem(emptyList(), 600, 1080, null))
    }

    @Test
    fun `a cap ends after it starts, lasts a day at most, and is longer than its amount`() {
        assertEquals(R.string.fine_tune_cap_end_before, FineTuneRules.problem(listOf(1), 1260, 60, 30))
        assertNull(FineTuneRules.problem(listOf(1), 1260, FineTuneRules.end(60, nextDay = true), 30))
        assertEquals(R.string.fine_tune_cap_day_at_most, FineTuneRules.problem(listOf(1), 1260, FineTuneRules.end(1320, nextDay = true), 30))
        assertEquals(R.string.fine_tune_cap_longer, FineTuneRules.problem(listOf(1), 1260, 1290, 30))
    }

    @Test
    fun `a box that isn't a real time comes first`() {
        assertEquals(R.string.fine_tune_real_time, FineTuneRules.problem(emptyList(), 600, 540, null, real = false))
    }

    @Test
    fun `minus and plus land on the step first, then move a step, round the clock`() {
        assertEquals(610, FineTuneRules.stepped(607, 10, later = true))
        assertEquals(600, FineTuneRules.stepped(607, 10, later = false))
        assertEquals(620, FineTuneRules.stepped(610, 10, later = true))
        assertEquals(600, FineTuneRules.stepped(610, 10, later = false))
        assertEquals(615, FineTuneRules.stepped(607, 15, later = true))
        assertEquals(630, FineTuneRules.stepped(600, 30, later = true))
        assertEquals(605, FineTuneRules.stepped(603, 5, later = true))
        // Round the clock: 23:55 + 5m is 00:00, and 00:00 − 5m is 23:55.
        assertEquals(0, FineTuneRules.stepped(1435, 5, later = true))
        assertEquals(1435, FineTuneRules.stepped(0, 5, later = false))
    }

    @Test
    fun `the boxes say a time on a 24-hour or a 12-hour phone, or none`() {
        assertEquals(607, FineTuneRules.parse("10", "07", is24 = true, pm = false))
        assertEquals(607, FineTuneRules.parse("10", "7", is24 = true, pm = false))
        assertEquals(0, FineTuneRules.parse("0", "00", is24 = true, pm = false))
        assertEquals(null, FineTuneRules.parse("24", "00", is24 = true, pm = false))
        assertEquals(null, FineTuneRules.parse("10", "60", is24 = true, pm = false))
        assertEquals(null, FineTuneRules.parse("", "00", is24 = true, pm = false))
        assertEquals(1327, FineTuneRules.parse("10", "07", is24 = false, pm = true))
        assertEquals(0, FineTuneRules.parse("12", "00", is24 = false, pm = false))
        assertEquals(720, FineTuneRules.parse("12", "00", is24 = false, pm = true))
        assertEquals(null, FineTuneRules.parse("0", "00", is24 = false, pm = false))
        assertEquals(null, FineTuneRules.parse("13", "00", is24 = false, pm = false))
        assertEquals("08", FineTuneRules.hourText(480, is24 = true))
        assertEquals("8", FineTuneRules.hourText(1200, is24 = false))
        assertEquals("12", FineTuneRules.hourText(0, is24 = false))
        assertEquals("07", FineTuneRules.minuteText(607))
    }

    @Test
    fun `only a cap whose end is at or before its start can end the next day`() {
        assertTrue(FineTuneRules.canEndNextDay(isCap = true, from = 1260, to = 60, nextDay = false))
        assertTrue(FineTuneRules.canEndNextDay(isCap = true, from = 1260, to = 1260, nextDay = false))
        assertFalse(FineTuneRules.canEndNextDay(isCap = false, from = 1260, to = 60, nextDay = false))
        assertFalse(FineTuneRules.canEndNextDay(isCap = true, from = 1260, to = 60, nextDay = true))
        // 00:00 is midnight, which needs no next day.
        assertFalse(FineTuneRules.canEndNextDay(isCap = true, from = 1260, to = 0, nextDay = false))
        assertFalse(FineTuneRules.canEndNextDay(isCap = true, from = 600, to = 1080, nextDay = false))
    }
}

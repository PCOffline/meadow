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
        assertEquals(R.string.limit_editor_cap_too_long, FineTuneRules.problem(listOf(1), 1260, 1290, 30))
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

package dev.pcoffline.meadow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The rules of limit presets (#255): names, places, and what a copy keeps. */
class PresetsTest {
    private val week = AppLimit(
        "", "", dailyMinutes = 60, weeklyMinutes = 0,
        dayMinutes = mapOf(6 to 120),
        caps = listOf(TimeCap(listOf(1, 2, 3, 4, 5), 1320, 1560, 30)),
        breaks = Breaks(45, 15),
    )
    private val nights = LimitPreset("p0", "No nights", week)

    @Test
    fun `a name has 1 to 30 letters without its end spaces, and no other preset has it in any case`() {
        assertEquals(PresetNameProblem.EMPTY, Presets.nameProblem("", emptyList()))
        assertEquals(PresetNameProblem.EMPTY, Presets.nameProblem("   ", emptyList()))
        assertNull(Presets.nameProblem("x".repeat(30), emptyList()))
        assertNull(Presets.nameProblem("  ${"x".repeat(30)}  ", emptyList()))
        assertEquals(PresetNameProblem.TOO_LONG, Presets.nameProblem("x".repeat(31), emptyList()))
        assertEquals(PresetNameProblem.TAKEN, Presets.nameProblem("no NIGHTS", listOf(nights)))
        assertEquals(PresetNameProblem.TAKEN, Presets.nameProblem(" No nights ", listOf(nights)))
        assertNull(Presets.nameProblem("No nights 2", listOf(nights)))
    }

    @Test
    fun `a new preset takes the first free place, and none is left after 20`() {
        assertEquals("p0", Presets.freeId(emptyList()))
        assertEquals("p1", Presets.freeId(listOf(nights)))
        // A deleted preset's place is taken again first.
        assertEquals("p0", Presets.freeId(listOf(nights.copy(id = "p1"), nights.copy(id = "p2"))))
        val full = (0 until LimitPreset.MAX).map { nights.copy(id = "p$it", name = "n$it") }
        assertNull(Presets.freeId(full))
        assertEquals((0..19).map { "p$it" }, Presets.ids)
    }

    @Test
    fun `a preset keeps what a limit holds back, with no app and no plant`() {
        val limit = week.copy(packageName = "com.tiktok", appName = "TikTok", plant = 3, schedule = Schedule.everyDay(TimeWindow(420, 1320)))
        val parts = Presets.partsOf(limit)
        assertEquals("", parts.packageName)
        assertEquals("", parts.appName)
        assertNull(parts.plant)
        assertEquals(limit.copy(packageName = "", appName = "", plant = null), parts)
        val fields = Presets.fields(limit)
        assertFalse("packageName" in fields)
        assertFalse("appName" in fields)
        assertFalse("plant" in fields)
        assertEquals(60, fields["dailyMinutes"])
        assertEquals(45, fields["breakAfterMinutes"])
    }

    @Test
    fun `a copy takes what the preset holds back, and keeps the app and plant of the limit`() {
        val tiktok = AppLimit("com.tiktok", "TikTok", dailyMinutes = 30, weeklyMinutes = 300, plant = 2)
        val copy = Presets.copyInto(nights, tiktok)
        assertEquals(nights.limit.copy(packageName = "com.tiktok", appName = "TikTok", plant = 2), copy)
        assertEquals(0, copy.weeklyMinutes)
    }
}

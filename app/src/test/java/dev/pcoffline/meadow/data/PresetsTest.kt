package dev.pcoffline.meadow.data

import dev.pcoffline.meadow.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Limit presets (#255): their names, places and what they store. */
class PresetsTest {
    private val noNights = AppLimit("", "", 60, 0, schedule = Schedule((1..7).associateWith { listOf(TimeWindow(420, 1320)) }))
    private fun preset(i: Int, name: String) = LimitPreset("p$i", name, noNights)
    private val two = listOf(preset(0, "No nights"), preset(1, "Work hours off"))

    @Test
    fun `a name that is new and short enough can be saved`() {
        assertNull(PresetNames.problem("Evenings", two))
        assertTrue(PresetNames.canSave("Evenings", two))
    }

    @Test
    fun `a blank name says nothing yet, and can't be saved`() {
        assertNull(PresetNames.problem("   ", two))
        assertFalse(PresetNames.canSave("", two))
        assertFalse(PresetNames.canSave("   ", two))
    }

    @Test
    fun `a name of up to 30 letters can be saved, and one longer can't`() {
        assertTrue(PresetNames.canSave("a".repeat(30), two))
        assertEquals(R.string.preset_name_long, PresetNames.problem("a".repeat(31), two))
        // The spaces around a name don't count.
        assertTrue(PresetNames.canSave("  " + "a".repeat(30) + "  ", two))
    }

    @Test
    fun `a name that a preset has is taken, whatever the case`() {
        assertEquals(R.string.preset_name_taken, PresetNames.problem("no NIGHTS", two))
        assertEquals(R.string.preset_name_taken, PresetNames.problem(" No nights ", two))
        assertFalse(PresetNames.canSave("No nights", two))
    }

    @Test
    fun `with 20 presets nothing more can be saved, and it says so at once`() {
        val full = List(LimitPreset.MAX) { preset(it, "Preset $it") }
        assertEquals(R.string.preset_full, PresetNames.problem("", full))
        assertEquals(R.string.preset_full, PresetNames.problem("Evenings", full))
        assertNull(PresetNames.freeId(full))
        assertEquals(LimitPreset.MAX, PresetNames.problemArg(R.string.preset_full))
        assertEquals(LimitPreset.NAME_MAX, PresetNames.problemArg(R.string.preset_name_long))
    }

    @Test
    fun `a new preset takes the first free place`() {
        assertEquals("p0", PresetNames.freeId(emptyList()))
        assertEquals("p2", PresetNames.freeId(two))
        assertEquals("p1", PresetNames.freeId(listOf(preset(0, "A"), preset(2, "B"))))
    }

    @Test
    fun `presets are in order of name, whatever the case`() {
        val sorted = PresetNames.sorted(listOf(preset(0, "work"), preset(1, "Evenings"), preset(2, "apps")))
        assertEquals(listOf("apps", "Evenings", "work"), sorted.map { it.name })
    }

    @Test
    fun `a preset keeps the parts of a limit, and no app or plant`() {
        val limit = AppLimit(
            "com.app", "App", 45, 300,
            schedule = noNights.schedule,
            dayMinutes = mapOf(6 to 90),
            caps = listOf(TimeCap(listOf(6, 7), 600, 720, 20)),
            plant = 3,
            breaks = Breaks(30, 10),
        )
        val preset = LimitPreset.of("p4", "  Weekends  ", limit)
        assertEquals("Weekends", preset.name)
        assertEquals("", preset.limit.packageName)
        assertEquals("", preset.limit.appName)
        assertNull(preset.limit.plant)

        val stored = LimitPreset.toFirestore(preset)
        assertFalse("packageName" in stored)
        assertFalse("appName" in stored)
        assertFalse("plant" in stored)
        assertEquals("Weekends", stored["name"])
        assertEquals(preset, LimitPreset.fromFirestore("p4", stored))
    }

    @Test
    fun `a preset copied for an app takes that app's names and keeps its plant`() {
        val copy = preset(0, "No nights").forApp("com.app", "App", 2)
        assertEquals(noNights.copy(packageName = "com.app", appName = "App", plant = 2), copy)
    }

    @Test
    fun `a stored preset with no name is no preset`() {
        assertNull(LimitPreset.fromFirestore("p0", mapOf("dailyMinutes" to 30L)))
        assertNull(LimitPreset.fromFirestore("p0", mapOf("name" to " ", "dailyMinutes" to 30L)))
        assertNull(LimitPreset.fromFirestore("p0", null))
    }

    @Test
    fun `a preset card's preset is read with its name and limit, and anything else is no preset`() {
        val stored = LimitPreset.toFirestore(preset(3, "No nights"))
        assertEquals(LimitPreset("", "No nights", noNights), presetOrNull(stored))
        assertNull(presetOrNull(stored - "name"))
        assertNull(presetOrNull("No nights"))
        assertNull(presetOrNull(null))
    }
}

package dev.pcoffline.meadow.ui.limits

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Copying a preset into the editor, and × (#255). */
class PresetChoiceTest {
    @Test
    fun `a tap copies the preset and keeps the fields from before`() {
        val choice = PresetChoice<String>().pick("p0", "own")
        assertEquals(PresetChoice("p0", "own"), choice)
    }

    @Test
    fun `a tap on the picked preset does nothing`() {
        assertNull(PresetChoice("p0", "own").pick("p0", "edited"))
    }

    @Test
    fun `x brings back the limit from before any preset`() {
        val (choice, fields) = PresetChoice("p0", "own").clear("p0's fields")
        assertEquals(PresetChoice<String>(), choice)
        assertEquals("own", fields)
    }

    @Test
    fun `x brings back the limit from before the first preset, also after another was picked`() {
        val first = PresetChoice<String>().pick("p0", "own")!!
        val second = first.pick("p1", "p0's fields")!!
        assertEquals("p1", second.picked)
        assertEquals("own", second.clear("p1's fields").second)
    }

    @Test
    fun `an edit after the copy keeps the preset picked, and x still brings back the limit from before`() {
        val choice = PresetChoice<String>().pick("p0", "own")!!
        // An edit changes the fields, not the choice.
        assertEquals("p0", choice.picked)
        assertEquals("own", choice.clear("p0's fields, edited").second)
    }

    @Test
    fun `after x, a new pick starts again from the fields as they are`() {
        val cleared = PresetChoice("p0", "own").clear("p0's fields").first
        assertEquals(PresetChoice("p1", "own, edited"), cleared.pick("p1", "own, edited"))
    }
}

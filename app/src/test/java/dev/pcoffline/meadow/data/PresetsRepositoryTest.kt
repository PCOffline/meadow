package dev.pcoffline.meadow.data

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Limit presets on the account (#255), against the emulators. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PresetsRepositoryTest : EmulatorTest() {
    private val presets by lazy { PresetsRepository(backend) }
    private val tiktok = AppLimit("com.tiktok", "TikTok", dailyMinutes = 60, weeklyMinutes = 0, plant = 2, breaks = Breaks(45, 15))

    @Test
    fun `a preset is saved without its app, listed oldest first, and deleted`() {
        val robin = person("Robin")
        onBackend {
            presets.save("  No nights  ", tiktok, emptyList())
            val one = presets.presetsOf(robin.uid).firstWhere { it.size == 1 }
            assertEquals(LimitPreset("p0", "No nights", Presets.partsOf(tiktok)), one.single())
            presets.save("Work hours off", tiktok.copy(dailyMinutes = 30), one)
            val two = presets.presetsOf(robin.uid).firstWhere { it.size == 2 }
            assertEquals(listOf("No nights", "Work hours off"), two.map { it.name })
            assertEquals(listOf("p0", "p1"), two.map { it.id })

            presets.delete("p0")
            val left = presets.presetsOf(robin.uid).firstWhere { it.size == 1 }
            assertEquals("Work hours off", left.single().name)
            // The free place is taken again.
            presets.save("Nights off", tiktok, left)
            assertEquals(setOf("p0", "p1"), presets.presetsOf(robin.uid).firstWhere { it.size == 2 }.map { it.id }.toSet())
        }
    }

    @Test
    fun `a name that is taken or too long, a limit that holds nothing back, or a 21st preset is refused`() {
        person("Robin")
        val nights = LimitPreset("p0", "No nights", Presets.partsOf(tiktok))
        fun refused(name: String, limit: AppLimit, current: List<LimitPreset>): Int {
            val e = assertThrows(FriendlyException::class.java) { onBackend { presets.save(name, limit, current) } }
            return e.messageRes
        }
        assertEquals(R.string.preset_name_taken, refused("NO NIGHTS", tiktok, listOf(nights)))
        assertEquals(R.string.preset_name_long, refused("x".repeat(31), tiktok, emptyList()))
        assertEquals(R.string.preset_name_needed, refused(" ", tiktok, emptyList()))
        assertEquals(R.string.error_set_a_limit, refused("Nothing", AppLimit("com.tiktok", "TikTok", 0, 0), emptyList()))
        val full = (0 until LimitPreset.MAX).map { nights.copy(id = "p$it", name = "n$it") }
        assertEquals(R.string.presets_full, refused("One more", tiktok, full))
    }

    @Test
    fun `the security rules keep a preset from changing in place`() {
        val robin = person("Robin")
        onBackend { presets.save("No nights", tiktok, emptyList()) }
        // A phone with an old list would save over p0: the rules refuse it.
        assertThrows(Exception::class.java) { onBackend { presets.save("Nights off", tiktok, emptyList()) } }
        onBackend { assertTrue(presets.presetsOf(robin.uid).firstWhere { it.isNotEmpty() }.single().name == "No nights") }
    }
}

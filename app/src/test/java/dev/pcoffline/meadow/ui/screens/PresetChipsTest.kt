package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Starting a limit from a preset (#255): copy, the picked chip, and its ×. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class PresetChipsTest : ScreenTest() {
    private val pkg = "com.zhiliaoapp.musically"
    private val nights = LimitPreset("p0", "No nights", AppLimit("", "", dailyMinutes = 60, weeklyMinutes = 0, breaks = Breaks(45, 15)))
    private val work = LimitPreset("p1", "Work hours off", AppLimit("", "", dailyMinutes = 20, weeklyMinutes = 0))
    private val existing = AppLimit(pkg, "TikTok", dailyMinutes = 45, weeklyMinutes = 0)

    private fun editor(presets: List<LimitPreset> = listOf(nights, work), saved: AppLimit? = existing) = show {
        LimitEditor(pkg, LimitEditorState(existing = saved, appName = "TikTok", loaded = true, presets = presets), onDone = {})
    }

    private fun daily(value: String) = compose.onNodeWithContentDescription("${text(R.string.limit_editor_daily)} $value")

    /** The field for a break after 45m, as the No nights preset has it. */
    private fun breakAfter() = compose.onNodeWithContentDescription("${text(R.string.breaks_after)} 45m")

    private fun chip(name: String) = compose.onNode(hasText(name))

    private fun picked(name: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text(R.string.preset_picked)) and hasText(name)

    @Test
    fun `a tap copies a preset, and the picked chip says so and does nothing`() {
        editor()
        node(R.string.preset_start_from).assertExists()
        daily("45m").assertExists()
        chip("No nights").performScrollTo().assertHasClickAction().performClick()
        daily("1h").assertExists()
        breakAfter().performScrollTo().assertExists()
        compose.onNode(picked("No nights")).assertExists().assertHasNoClickAction()
        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "No nights")).assertExists()
        // The other chip isn't picked, and has no ×.
        compose.onNode(picked("Work hours off")).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).assertDoesNotExist()
        assertAccessible()
    }

    @Test
    fun `another preset replaces the first, and the x brings back the limit from before any preset`() {
        editor()
        chip("No nights").performScrollTo().performClick()
        daily("1h").assertExists()
        chip("Work hours off").performScrollTo().performClick()
        daily("20m").assertExists()
        compose.onNode(picked("Work hours off")).assertExists()
        compose.onNode(picked("No nights")).assertDoesNotExist()
        // Work hours off has no breaks: none stay from the first preset.
        breakAfter().assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).performScrollTo().performClick()
        daily("45m").assertExists()
        compose.onNode(picked("Work hours off")).assertDoesNotExist()
        // Each chip can be tapped again.
        chip("Work hours off").assertHasClickAction()
        chip("No nights").assertHasClickAction()
    }

    @Test
    fun `an edit after the copy keeps the chip picked, and the x still brings back the limit from before`() {
        editor()
        chip("No nights").performScrollTo().performClick()
        // Breaks off: a change to the copy.
        compose.onNode(isToggleable() and hasText(text(R.string.breaks_title))).performScrollTo().performClick()
        breakAfter().assertDoesNotExist()
        compose.onNode(picked("No nights")).assertExists()
        daily("1h").assertExists()
        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "No nights")).performScrollTo().performClick()
        daily("45m").assertExists()
        breakAfter().assertDoesNotExist()
    }

    @Test
    fun `a new limit can start from a preset too`() {
        editor(saved = null)
        chip("Work hours off").performScrollTo().performClick()
        daily("20m").assertExists()
        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).performScrollTo().performClick()
        daily("30m").assertExists()
    }

    @Test
    fun `with no presets there are no chips`() {
        editor(presets = emptyList())
        node(R.string.preset_start_from).assertDoesNotExist()
    }
}

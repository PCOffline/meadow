package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.limits.TapADay
import dev.pcoffline.meadow.ui.limits.WeekGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** The guide to the week card: its five steps, once by itself, and again from the ?. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WeekGuideTest : ScreenTest() {
    private val pkg = "com.instagram.android"

    @Test
    fun `the guide has five steps, and Got it on the last closes it`() {
        var done = 0
        show { WeekGuide("Instagram", DayOfWeek.MONDAY) { done++ } }
        node(R.string.guide_draw_title, "Instagram").assertExists()
        compose.onNodeWithContentDescription(text(R.string.guide_step, 1, 5)).assertExists()
        assertAccessible()
        listOf(R.string.guide_stretch_title, R.string.guide_day_title, R.string.guide_tools_title, R.string.guide_time_title).forEach {
            node(R.string.guide_next).performClick()
            node(it).assertExists()
        }
        compose.onNodeWithContentDescription(text(R.string.guide_step, 5, 5)).assertExists()
        node(R.string.action_back).performClick()
        node(R.string.guide_tools_title).assertExists()
        node(R.string.guide_next).performClick()
        node(R.string.guide_done).performClick()
        assertEquals(1, done)
    }

    @Test
    fun `Tap a day shows the day names, Saturday picked and its bar open, still with animations off`() {
        show { Column { TapADay(listOf(1, 2, 3, 4, 5, 6, 7), still = true) } }
        (1..7).forEach { compose.onNodeWithText(DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault())).assertExists() }
        compose.onNodeWithText(DayOfWeek.SATURDAY.getDisplayName(TextStyle.FULL, Locale.getDefault())).assertExists()
        listOf(R.string.week_day_all, R.string.week_day_hours, R.string.week_day_resting).forEach { node(it).assertExists() }
        listOf(R.string.week_add_hours, R.string.week_add_cap, R.string.week_day_limit, R.string.week_duplicate).forEach { node(it).assertExists() }
        compose.onNode(hasText(text(R.string.week_day_all)) and isSelected()).assertExists()
    }

    @Test
    fun `a screen reader reads only the text of Tap a day, not its picture`() {
        show { WeekGuide("Instagram", DayOfWeek.MONDAY) {} }
        node(R.string.guide_next).performClick()
        node(R.string.guide_next).performClick()
        node(R.string.guide_day_text).assertExists()
        node(R.string.week_add_hours).assertDoesNotExist()
        compose.onNodeWithText(DayOfWeek.SATURDAY.getDisplayName(TextStyle.FULL, Locale.getDefault())).assertDoesNotExist()
        assertAccessible()
    }

    @Test
    fun `Skip on the first step closes it`() {
        var done = 0
        show { WeekGuide("Instagram", DayOfWeek.MONDAY) { done++ } }
        node(R.string.guide_skip).performClick()
        assertEquals(1, done)
    }

    @Test
    fun `the editor shows the guide by itself once, and again from the question mark`() {
        show {
            Column {
                LimitEditor(pkg, LimitEditorState(existing = AppLimit(pkg, "Instagram", 30, 0), appName = "Instagram", loaded = true), onDone = {}, firstTimeGuide = true)
            }
        }
        node(R.string.guide_draw_title, "Instagram").assertExists()
        node(R.string.guide_skip).performClick()
        assertTrue(AppGraph.store.weekGuideSeen.value)
        node(R.string.guide_draw_title, "Instagram").assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.week_help)).performClick()
        node(R.string.guide_draw_title, "Instagram").assertExists()
    }

    @Test
    fun `once seen, the guide doesn't show by itself`() {
        AppGraph.store.setWeekGuideSeen()
        show {
            LimitEditor(pkg, LimitEditorState(existing = AppLimit(pkg, "Instagram", 30, 0), appName = "Instagram", loaded = true), onDone = {}, firstTimeGuide = true)
        }
        node(R.string.guide_draw_title, "Instagram").assertDoesNotExist()
    }
}

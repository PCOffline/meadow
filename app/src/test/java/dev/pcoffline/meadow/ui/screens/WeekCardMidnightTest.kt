package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * Midnight on the week card (#247): a drag stays on its day, and only a cap goes past midnight,
 * with Past midnight or Fine-tune's End the next day.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class WeekCardMidnightTest : ScreenTest() {
    private var limit by mutableStateOf(WeekLimit(null, emptyList(), 30, 0, emptyMap()))
    private val snackbar = SnackbarHostState()

    private fun card(schedule: Schedule? = null, caps: List<TimeCap> = emptyList()) {
        limit = limit.copy(schedule = schedule, caps = caps)
        compose.setContent {
            MeadowTheme(GardenTheme.MEADOW, DarkMode.LIGHT) {
                AppBackground {
                    CompositionLocalProvider(LocalSnackbar provides snackbar) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            WeekCard(limit, DayOfWeek.MONDAY, 30, enabled = true, onChange = { limit = it }, onStep = {}, onHelp = {})
                        }
                    }
                }
            }
        }
    }

    private fun dayName(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())
    private fun day(day: Int): SemanticsNodeInteraction = compose.onNode(
        SemanticsMatcher("the grid's ${dayName(day)}") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith(dayName(day) + ".") } == true
        },
    )
    private fun desc(d: Int) = day(d).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
    private fun tap(d: Int, hour: Float) {
        day(d).performScrollTo().performTouchInput { click(Offset(center.x, height * hour / 24f)) }
        compose.waitForIdle()
    }
    private fun centreX(d: Int) = day(d).fetchSemanticsNode().boundsInRoot.center.x

    /** A drag on the handle at [at] o'clock on [d], two hours away first, then to [to] o'clock over [toDay]. */
    private fun dragHandle(d: Int, at: Float, to: Float, toDay: Int = d) {
        val shift = centreX(toDay) - centreX(d)
        day(d).performScrollTo().performTouchInput {
            down(Offset(center.x, height * at / 24f))
            moveTo(Offset(center.x, height * (at - 2) / 24f))
            moveTo(Offset(center.x + shift, height * to / 24f))
            up()
        }
        compose.waitForIdle()
    }

    /** A long press at [from] o'clock on [d], then a drag to [to] o'clock over [toDay]. */
    private fun drawOn(d: Int, toDay: Int, from: Float, to: Float) {
        val shift = centreX(toDay) - centreX(d)
        day(d).performScrollTo().performTouchInput {
            down(Offset(center.x, height * from / 24f))
            advanceEventTime(1_000)
            moveTo(Offset(center.x + shift / 2, height * (from + to) / 2 / 24f))
            moveTo(Offset(center.x + shift, height * to / 24f))
            up()
        }
        compose.waitForIdle()
    }

    private fun windows(d: Int) = limit.schedule?.days?.get(d)

    @Test
    fun `an end handle dragged over the next day moves its own day's end, and stops at 24 00`() {
        card(Schedule(mapOf(1 to listOf(TimeWindow(600, 1320)), 2 to listOf(TimeWindow(600, 1320)))))
        tap(1, 14f)
        dragHandle(1, 22f, 23f, toDay = 2)
        assertEquals(listOf(TimeWindow(600, 1380)), windows(1))
        assertEquals(listOf(TimeWindow(600, 1320)), windows(2))
        // Below the grid, the end stops at 24:00.
        tap(1, 14f)
        tap(1, 14f)
        dragHandle(1, 23f, 25f, toDay = 2)
        assertEquals(listOf(TimeWindow(600, 1440)), windows(1))
        assertEquals(listOf(TimeWindow(600, 1320)), windows(2))
    }

    @Test
    fun `a start handle stops at 00 00`() {
        card(Schedule(mapOf(1 to listOf(TimeWindow(60, 600)))))
        tap(1, 5f)
        // Down past the touch slop first, then up above the grid.
        day(1).performScrollTo().performTouchInput {
            down(Offset(center.x, height * 1f / 24f))
            moveTo(Offset(center.x, height * 3f / 24f))
            moveTo(Offset(center.x, height * -1f / 24f))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(TimeWindow(0, 600)), windows(1))
    }

    @Test
    fun `drawing across days draws the same hours on each day and never past 24 00`() {
        // Thursday has hours of its own: a drawing that went past midnight would give it 00:00–01:00 too.
        card(Schedule(mapOf(4 to listOf(TimeWindow(600, 900)))))
        drawOn(1, 3, 22f, 25f)
        listOf(1, 2, 3).forEach { assertEquals(listOf(TimeWindow(1320, 1440)), windows(it)) }
        assertEquals(listOf(TimeWindow(600, 900)), windows(4))
        assertNull(windows(5))
    }

    @Test
    fun `Past midnight takes a cap to 01 00 the next day, and End at midnight brings it back`() {
        card(caps = listOf(TimeCap(listOf(1), 1260, 1440, 30)))
        tap(1, 22.5f)
        node(R.string.week_end_at_midnight).assertDoesNotExist()
        node(R.string.week_past_midnight).performScrollTo().performClick()
        assertEquals(TimeCap(listOf(1), 1260, 1500, 30), limit.caps.single())
        assertTrue(desc(1), desc(1).contains(text(R.string.week_a11y_cap_next_day, "30m", clockText(1260), clockText(60))))
        node(R.string.week_past_midnight).assertDoesNotExist()
        node(R.string.week_end_at_midnight).performScrollTo().performClick()
        assertEquals(TimeCap(listOf(1), 1260, 1440, 30), limit.caps.single())
    }

    @Test
    fun `a cap from 00 00 to 24 00 has no Past midnight, since it would last more than a day`() {
        card(caps = listOf(TimeCap(listOf(1), 0, 1440, 30)))
        tap(1, 12f)
        node(R.string.week_amount).assertExists()
        node(R.string.week_past_midnight).assertDoesNotExist()
    }

    @Test
    fun `Fine-tune for a cap past midnight says where it ends, and an end before the start can end the next day`() {
        card(caps = listOf(TimeCap(listOf(1), 1260, 1500, 30)))
        tap(1, 22f)
        node(R.string.week_fine_tune).performScrollTo().performClick()
        node(R.string.fine_tune_ends_next_day, clockText(60)).assertExists()
        node(R.string.fine_tune_end_same_day).performClick()
        node(R.string.fine_tune_cap_end_before).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
        node(R.string.fine_tune_end_next_day).performClick()
        node(R.string.fine_tune_cap_end_before).assertDoesNotExist()
        node(R.string.action_ok).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(TimeCap(listOf(1), 1260, 1500, 30), limit.caps.single())
    }

    @Test
    fun `Fine-tune for hours has no next day, says 00 00 is midnight, and saves no end before the start`() {
        card(Schedule(mapOf(1 to listOf(TimeWindow(1320, 1440)))))
        tap(1, 23f)
        node(R.string.week_fine_tune).performScrollTo().performClick()
        node(R.string.fine_tune_ends_midnight).assertExists()
        compose.onNodeWithText(text(R.string.fine_tune_ends)).performClick()
        compose.onNodeWithText(clockText(1260)).performScrollTo().performClick()
        node(R.string.schedule_bad_window).assertExists()
        node(R.string.fine_tune_end_next_day).assertDoesNotExist()
        node(R.string.action_ok).assertIsNotEnabled()
    }
}

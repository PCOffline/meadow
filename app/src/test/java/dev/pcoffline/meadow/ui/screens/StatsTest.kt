package dev.pcoffline.meadow.ui.screens

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performSemanticsAction
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Progress
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.stats.Period
import dev.pcoffline.meadow.ui.stats.PeriodStats
import dev.pcoffline.meadow.ui.stats.Selection
import dev.pcoffline.meadow.ui.stats.StatsContent
import dev.pcoffline.meadow.ui.stats.StatsUiState
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.colorSchemeFor
import dev.pcoffline.meadow.ui.theme.gardenColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import dev.pcoffline.meadow.ui.components.StalkBarChart
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.math.abs

/** Growth's numbers: honest about days it has no record of, and coloured by whether they're good news. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class StatsTest : ScreenTest() {
    private val week = DemoGarden.stats
    private val min = 60_000L

    /** The colour just inside the pill holding [text], beside the words. */
    private fun pillColour(text: String): Color {
        val bounds = compose.onNodeWithText(text, substring = true).fetchSemanticsNode().boundsInRoot
        val shot = compose.onNode(isRoot()).captureToImage().toPixelMap()
        return shot[(bounds.left - 4).toInt(), bounds.center.y.toInt()]
    }

    private fun assertClose(expected: Color, actual: Color) = assertTrue(
        "expected $expected, was $actual",
        abs(expected.red - actual.red) < 0.02f && abs(expected.green - actual.green) < 0.02f && abs(expected.blue - actual.blue) < 0.02f,
    )

    @Test
    fun `less screen time than before is green`() {
        show { StatsContent(week) }
        assertClose(gardenColors(GardenTheme.MEADOW, dark = false).better, pillColour("less than"))
    }

    @Test
    fun `more screen time than before is red`() {
        show { StatsContent(week.copy(stats = week.stats!!.copy(previousTotalMs = 600 * min))) }
        assertClose(colorSchemeFor(GardenTheme.MEADOW, dark = false).errorContainer, pillColour("more than"))
    }

    @Test
    fun `a change under 1 percent is about the same, not less`() {
        val total = week.stats!!.totalMs
        // A little more than before: 0.5%.
        show { StatsContent(week.copy(stats = week.stats!!.copy(previousTotalMs = total - total / 200))) }
        compose.onNodeWithText("About the same as", substring = true).assertExists()
        compose.onNodeWithText("less than", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a day with no record is said so, left out of the average, and nothing is compared`() {
        val s = week.stats!!
        // Monday has no record: the rest add up to 6 days of 60 minutes.
        val days = s.days.mapIndexed { i, (day, _) -> day to if (i == 0) null else 60 * min }
        show { StatsContent(week.copy(stats = s.copy(days = days, totalMs = 360 * min, previousTotalMs = null))) }
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.stats_missing_days, 1, 1)).assertExists()
        // The average, and the top of the graph's scale.
        compose.onAllNodesWithText("1h").assertCountEquals(2)
        assertTrue(compose.onAllNodes(hasText("than", substring = true)).fetchSemanticsNodes().isEmpty())
        assertEquals(60 * min, s.copy(days = days).dailyAverageMs(s.to))
    }

    @Test
    fun `the current period shows progress over the weeks, past ones don't`() {
        val now = week.selection.copy(offset = 0)
        var state by mutableStateOf(week.copy(selection = now, stats = week.stats!!.copy(selection = now), progress = DemoGarden.progress))
        show { StatsContent(state) }
        node(R.string.progress_title).assertExists()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.progress_calmer_weeks, 3, 3)).assertExists()
        node(R.string.progress_kept, 5, 7).assertExists()
        // The summary already compares the week with the last; the card doesn't say it again.
        assertEquals(1, compose.onAllNodesWithText("less than", substring = true).fetchSemanticsNodes().size)
        assertAccessible()

        state = week.copy(progress = DemoGarden.progress)
        compose.waitForIdle()
        node(R.string.progress_title).assertDoesNotExist()
    }

    @Test
    fun `progress with nothing to show yet stays out of the way`() {
        val now = week.selection.copy(offset = 0)
        show { StatsContent(week.copy(selection = now, stats = week.stats!!.copy(selection = now), progress = Progress(null, 0, 0, 0))) }
        node(R.string.progress_title).assertDoesNotExist()
    }

    @Test
    fun `a day of the month opens on its own, by tap or by a screen reader, but days still to come don't`() {
        val today = Days.today()
        val from = today.withDayOfMonth(1)
        val to = from.plusMonths(1).minusDays(1)
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }
            .map { it to if (it.isAfter(today)) 0L else 30 * min }.toList()
        val month = Selection(Period.MONTH, 0)
        val stats = PeriodStats(month, from, to, days, apps = emptyList(), totalMs = today.dayOfMonth * 30 * min, previousTotalMs = null)
        val opened = mutableListOf<LocalDate>()
        show { StatsContent(StatsUiState(month, stats), onOpenDay = { opened += it }) }

        val openDay = text(R.string.stats_open_day)
        val pickable = compose.onAllNodes(SemanticsMatcher("opens a day") { it.config.getOrNull(SemanticsActions.OnClick)?.label == openDay })
        assertEquals(today.dayOfMonth, pickable.fetchSemanticsNodes().size)
        pickable[0].performTouchInput { click() }
        val last = pickable[today.dayOfMonth - 1]
        assertTrue(last.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single().endsWith(", 30m"))
        // As a screen reader's double tap does it.
        last.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(from, today), opened)
        assertAccessible()
    }

    @Test
    fun `after moving to another month, a tap opens a day of that month`() {
        val today = Days.today()
        fun month(back: Long): StatsUiState {
            val from = today.withDayOfMonth(1).minusMonths(back)
            val to = from.plusMonths(1).minusDays(1)
            val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { it to 30 * min }.toList()
            val selection = Selection(Period.MONTH, -back.toInt())
            return StatsUiState(selection, PeriodStats(selection, from, to, days, apps = emptyList(), totalMs = days.size * 30 * min, previousTotalMs = null))
        }
        var state by mutableStateOf(month(2))
        val opened = mutableListOf<LocalDate>()
        show { StatsContent(state, onOpenDay = { opened += it }) }
        val openDay = text(R.string.stats_open_day)
        val firstDay = { compose.onAllNodes(SemanticsMatcher("opens a day") { it.config.getOrNull(SemanticsActions.OnClick)?.label == openDay })[0] }

        firstDay().performTouchInput { click() }
        state = month(1)
        compose.waitForIdle()
        firstDay().performTouchInput { click() }
        assertEquals(listOf(today.withDayOfMonth(1).minusMonths(2), today.withDayOfMonth(1).minusMonths(1)), opened)
    }

    @Test
    fun `a day picked from the month is shown as that day, never one still to come`() {
        val today = Days.today()
        assertEquals(Selection(Period.DAY, -3), Selection.ofDay(today.minusDays(3), today))
        assertEquals(Selection(Period.DAY, 0), Selection.ofDay(today, today))
        assertEquals(Selection(Period.DAY, 0), Selection.ofDay(today.plusDays(2), today))
    }

    @Test
    fun `the time graph says its unit, with its top in hours and its base`() {
        show { StalkBarChart(values = listOf(30f, 200f, 95f), labels = listOf("Mon", "Tue", "Wed")) }
        // On screen, but read out once, in the description below.
        val hidden = hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        compose.onNode(hasText("4h") and hidden, useUnmergedTree = true).assertExists()
        compose.onNode(hasText("0") and hidden, useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription(text(R.string.chart_axis_description, "4h"), substring = true).assertExists()
    }

}

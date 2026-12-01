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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * Many edits in a row on the week card (#239): each edit starts from the limit as the edit before
 * it left it, and changes only the days it is made on.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class WeekCardEditsTest : ScreenTest() {
    private val pkg = "com.instagram.android"
    private var limit by mutableStateOf(WeekLimit(null, emptyList(), 30, 0, emptyMap()))
    private val snackbar = SnackbarHostState()

    private fun card() = compose.setContent {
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

    // The editor reads the drag step this phone keeps: 30m shows the whole day. Put back after each test.
    private var savedStep: Int? = null

    @Before
    fun wholeDay() {
        savedStep = AppGraph.store.dragStep(pkg)
        AppGraph.store.setDragStep(pkg, 30)
    }

    @After
    fun putBackStep() = AppGraph.store.setDragStep(pkg, savedStep ?: 0)

    private fun editor(existing: AppLimit?) = show {
        LimitEditor(pkg, LimitEditorState(existing = existing, appName = "Instagram", loaded = true), onDone = {})
    }

    private fun dayName(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())

    /** The grid's node for [day], which a screen reader reads. */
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

    /** A long press at [from] o'clock on [d], then a drag to [to], at [xShift] of the column's width from its centre. */
    private fun drawOn(d: Int, from: Float, to: Float, xShift: Float = 0f) {
        day(d).performScrollTo().performTouchInput {
            val x = center.x + width * xShift
            down(Offset(x, height * from / 24f))
            advanceEventTime(1_000)
            moveTo(Offset(x, height * (from + to) / 2 / 24f))
            moveTo(Offset(x, height * to / 24f))
            up()
        }
        compose.waitForIdle()
    }

    /** A drag on the handle at [at] o'clock on [d] to [to]: two hours up first, past the touch slop. */
    private fun dragHandle(d: Int, at: Float, to: Float) {
        day(d).performScrollTo().performTouchInput {
            down(Offset(center.x, height * at / 24f))
            moveTo(Offset(center.x, height * (at - 2) / 24f))
            moveTo(Offset(center.x, height * to / 24f))
            up()
        }
        compose.waitForIdle()
    }

    /** What a screen reader says of a day's hours: null allows all of it. */
    private fun hoursSaid(windows: List<TimeWindow>?): String = when {
        windows == null -> text(R.string.week_a11y_all_day)
        windows.isEmpty() -> text(R.string.week_a11y_resting)
        else -> text(R.string.week_a11y_hours, windows.joinToString(", ") { text(R.string.schedule_window, clockText(it.from), clockText(it.to)) })
    }

    /** Each of the seven days reads as [week] says: a day that isn't in it allows all of it. */
    private fun assertDaysRead(week: Map<Int, List<TimeWindow>>, after: String) {
        for (d in 1..7) {
            val said = desc(d)
            assertTrue("After $after, ${dayName(d)} reads \"$said\"", said.startsWith("${dayName(d)}. ${hoursSaid(week[d])}."))
        }
    }

    private val sun = 7 to listOf(TimeWindow(600, 1080))

    /**
     * Six edits in a row: draw, draw, resize, Fine-tune, remove, draw. [check] gets the week as it
     * must be after each one.
     */
    private fun sixEdits(check: (after: String, week: Map<Int, List<TimeWindow>>) -> Unit) {
        drawOn(7, 10f, 18f)
        check("drawing Sunday", mapOf(sun))

        drawOn(1, 10f, 18f)
        check("drawing Monday", mapOf(sun, 1 to listOf(TimeWindow(600, 1080))))

        // Monday's new hours are picked: its end handle moves to 20:00.
        dragHandle(1, 18f, 20f)
        check("resizing Monday", mapOf(sun, 1 to listOf(TimeWindow(600, 1200))))

        node(R.string.week_fine_tune).performScrollTo().performClick()
        compose.onNodeWithContentDescription(dayName(2)).performClick()
        node(R.string.action_ok).performClick()
        compose.waitForIdle()
        check("Fine-tune adds Tuesday", mapOf(sun, 1 to listOf(TimeWindow(600, 1200)), 2 to listOf(TimeWindow(600, 1200))))

        tap(7, 14f)
        node(R.string.week_remove).performScrollTo().performClick()
        compose.waitForIdle()
        check("removing Sunday's hours", mapOf(1 to listOf(TimeWindow(600, 1200)), 2 to listOf(TimeWindow(600, 1200))))

        drawOn(3, 9f, 17f)
        check(
            "drawing Wednesday",
            mapOf(1 to listOf(TimeWindow(600, 1200)), 2 to listOf(TimeWindow(600, 1200)), 3 to listOf(TimeWindow(540, 1020))),
        )
    }

    @Test
    fun `on the card, each of many edits in a row changes only its own days`() {
        card()
        sixEdits { after, week ->
            assertEquals("After $after", Schedule(week), limit.schedule)
            assertDaysRead(week, after)
        }
    }

    @Test
    fun `in the editor, each of many edits in a row changes only its own days`() {
        editor(null)
        sixEdits { after, week -> assertDaysRead(week, after) }
    }

    // As reported: a new limit, then Sunday, Monday and Tuesday drawn one at a time.
    @Test
    fun `in the editor, drawing one day at a time keeps the days drawn before`() {
        editor(null)
        drawOn(7, 10f, 18f)
        drawOn(1, 10f, 18f)
        drawOn(2, 9f, 17f)
        assertDaysRead(mapOf(sun, 1 to listOf(TimeWindow(600, 1080)), 2 to listOf(TimeWindow(540, 1020))), "drawing Tuesday")
    }

    @Test
    fun `in the editor, resizing one day keeps the other days`() {
        val week = Schedule(mapOf(sun, 1 to listOf(TimeWindow(600, 1080)), 2 to listOf(TimeWindow(540, 1020))))
        editor(AppLimit(pkg, "Instagram", dailyMinutes = 30, weeklyMinutes = 0, schedule = week))
        tap(2, 12f)
        dragHandle(2, 17f, 19f)
        assertDaysRead(mapOf(sun, 1 to listOf(TimeWindow(600, 1080)), 2 to listOf(TimeWindow(540, 1140))), "resizing Tuesday")
    }

    @Test
    fun `a long press on the next day near the picked hours' end draws there, and doesn't move the picked hours`() {
        card()
        drawOn(1, 10f, 18f)
        // Monday's hours are picked. The press is on Tuesday, a third of a column from Monday's end handle.
        drawOn(2, 18f, 20f, xShift = -0.3f)
        assertEquals(listOf(TimeWindow(600, 1080)), limit.schedule?.days?.get(1))
        assertEquals(listOf(TimeWindow(1080, 1200)), limit.schedule?.days?.get(2))
    }

    @Test
    fun `a cap made in this session moves with its handle`() {
        card()
        compose.runOnIdle { limit = limit.copy(caps = listOf(TimeCap(listOf(1), 840, 1320, 30))) }
        compose.waitForIdle()
        tap(1, 16f)
        dragHandle(1, 22f, 21f)
        assertEquals(1260, limit.caps.single().to)
    }

    @Test
    fun `a long press with no drag draws nothing and says how to draw`() {
        limit = limit.copy(schedule = Schedule(mapOf(sun)))
        card()
        day(1).performScrollTo().performTouchInput {
            down(Offset(center.x, height * 10f / 24f))
            advanceEventTime(1_000)
            up()
        }
        compose.waitForIdle()
        assertEquals(Schedule(mapOf(sun)), limit.schedule)
        assertEquals(text(R.string.week_drag_hint), snackbar.currentSnackbarData?.visuals?.message)
    }
}

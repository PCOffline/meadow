package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChangeOutcome
import dev.pcoffline.meadow.data.Connectivity
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Triage of #239 and #240: each test states what a person expects. A failing test shows the bug.
 * Not for merging: the pull request that carries it only runs it on CI.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class WeekCardTriageTest : ScreenTest() {
    private val pkg = "com.instagram.android"
    private var limit by mutableStateOf(WeekLimit(null, emptyList(), 30, 0, emptyMap()))
    private val snackbar = SnackbarHostState()

    private fun card() = compose.setContent {
        MeadowTheme(GardenTheme.MEADOW, DarkMode.LIGHT) {
            AppBackground {
                CompositionLocalProvider(LocalSnackbar provides snackbar) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        WeekCard(limit, DayOfWeek.MONDAY, 15, enabled = true, onChange = { limit = it }, onStep = {}, onHelp = {})
                    }
                }
            }
        }
    }

    private fun editor(existing: AppLimit?) = show {
        LimitEditor(pkg, LimitEditorState(existing = existing, appName = "Instagram", loaded = true), onDone = {})
    }

    private fun dayName(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())
    private fun day(day: Int): SemanticsNodeInteraction = compose.onNode(
        SemanticsMatcher("the grid's ${dayName(day)}") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith(dayName(day) + ".") } == true
        },
    )
    private fun desc(d: Int) = day(d).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
    private fun allDay(d: Int) = desc(d).contains(text(R.string.week_a11y_all_day))
    private fun tap(day: Int, hour: Float) = day(day).performTouchInput { click(Offset(center.x, height * hour / 24f)) }

    /** A long press at [from] o'clock on [d], then a drag to [to], at [xShift] of the column's width from its centre. */
    private fun drawOn(d: Int, from: Float, to: Float, xShift: Float = 0f) {
        day(d).performTouchInput {
            val x = center.x + width * xShift
            down(Offset(x, height * from / 24f)); advanceEventTime(1_000)
            moveTo(Offset(x, height * (from + to) / 2 / 24f)); moveTo(Offset(x, height * to / 24f)); up()
        }
        compose.waitForIdle()
    }

    private fun dragHandle(d: Int, at: Float, to: Float) {
        day(d).performTouchInput {
            down(Offset(center.x, height * at / 24f))
            moveTo(Offset(center.x, height * (at - 2) / 24f)); moveTo(Offset(center.x, height * to / 24f)); up()
        }
        compose.waitForIdle()
    }

    // #239, as reported: a new limit, then Sunday, Monday and Tuesday drawn one at a time, in the editor.
    @Test
    fun `in the editor, drawing one day at a time keeps the days drawn before`() {
        editor(null)
        drawOn(7, 10f, 18f)
        drawOn(1, 10f, 18f)
        assertFalse("Sunday after Monday: ${desc(7)}", allDay(7))
        drawOn(2, 9f, 17f)
        assertFalse("Sunday after Tuesday: ${desc(7)}", allDay(7))
        assertFalse("Monday after Tuesday: ${desc(1)}", allDay(1))
    }

    @Test
    fun `in the editor, resizing one day keeps the other days`() {
        val sunMon = Schedule(mapOf(7 to listOf(TimeWindow(600, 1080)), 1 to listOf(TimeWindow(600, 1080)), 2 to listOf(TimeWindow(540, 1020))))
        editor(AppLimit(pkg, "Instagram", dailyMinutes = 30, weeklyMinutes = 0, schedule = sunMon))
        tap(2, 12f)
        dragHandle(2, 17f, 19f)
        assertFalse("Sunday: ${desc(7)}", allDay(7))
        assertFalse("Monday: ${desc(1)}", allDay(1))
    }

    @Test
    fun `on the card, drawing one day at a time keeps the days drawn before`() {
        card()
        drawOn(7, 10f, 18f)
        drawOn(1, 10f, 18f)
        drawOn(2, 9f, 17f)
        assertEquals(listOf(TimeWindow(600, 1080)), limit.schedule?.days?.get(7))
        assertEquals(listOf(TimeWindow(600, 1080)), limit.schedule?.days?.get(1))
    }

    // #239, second suspect: Monday is still picked, and the long press on Tuesday lands near Monday's end handle.
    @Test
    fun `a long press on the next day near the picked hours' end draws there, and doesn't move the picked hours`() {
        card()
        drawOn(1, 10f, 18f)
        drawOn(2, 18f, 20f, xShift = -0.3f)
        assertEquals(listOf(TimeWindow(600, 1080)), limit.schedule?.days?.get(1))
        assertEquals(listOf(TimeWindow(1080, 1200)), limit.schedule?.days?.get(2))
    }

    // #240
    @Test
    fun `a cap's end handle moves its end`() {
        limit = limit.copy(caps = listOf(TimeCap(listOf(1), 840, 1320, 30)))
        card()
        tap(1, 16f)
        dragHandle(1, 22f, 21f)
        assertEquals(1260, limit.caps.single().to)
    }

    @Test
    fun `a cap's start handle moves its start`() {
        limit = limit.copy(caps = listOf(TimeCap(listOf(1), 840, 1320, 30)))
        card()
        tap(1, 16f)
        dragHandle(1, 14f, 15f)
        assertEquals(900, limit.caps.single().from)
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
    fun `a cap over allowed hours moves with its handle`() {
        limit = limit.copy(schedule = Schedule(mapOf(1 to listOf(TimeWindow(600, 1320)))), caps = listOf(TimeCap(listOf(1), 840, 1260, 30)))
        card()
        tap(1, 16f)
        dragHandle(1, 21f, 20f)
        assertEquals(1200, limit.caps.single().to)
    }

    @Test
    fun `a cap on several days moves from a handle on its second day`() {
        limit = limit.copy(caps = listOf(TimeCap(listOf(1, 2, 3), 840, 1320, 30)))
        card()
        tap(2, 16f)
        dragHandle(2, 22f, 21f)
        assertEquals(1260, limit.caps.single().to)
    }
}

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
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * A cap's handles on the week card (#240): on each of its days, each moves that end of the cap on
 * every day, and the cap stays on its own day. No dialog opens here, so the phone is tall.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class WeekCardCapHandlesTest : ScreenTest() {
    private var limit by mutableStateOf(WeekLimit(null, emptyList(), 30, 0, emptyMap()))
    private val snackbar = SnackbarHostState()

    private fun card(caps: List<TimeCap>, schedule: Schedule? = null) {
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
    private fun tap(day: Int, hour: Float) = day(day).performTouchInput { click(Offset(center.x, height * hour / 24f)) }

    /** A drag on the handle at [at] o'clock on [d], two hours up first (past the touch slop), then to [to] on [toDay]. */
    private fun dragHandle(d: Int, at: Float, to: Float, toDay: Int = d) {
        val shift = day(toDay).fetchSemanticsNode().boundsInRoot.center.x - day(d).fetchSemanticsNode().boundsInRoot.center.x
        day(d).performTouchInput {
            down(Offset(center.x, height * at / 24f))
            moveTo(Offset(center.x, height * (at - 2) / 24f))
            moveTo(Offset(center.x + shift, height * to / 24f))
            up()
        }
        compose.waitForIdle()
    }

    private fun snack(): String? {
        compose.waitForIdle()
        return snackbar.currentSnackbarData?.visuals?.message
    }

    @Test
    fun `a cap's end handle moves its end`() {
        card(listOf(TimeCap(listOf(1), 840, 1320, 30)))
        tap(1, 16f)
        dragHandle(1, 22f, 21f)
        assertEquals(TimeCap(listOf(1), 840, 1260, 30), limit.caps.single())
    }

    @Test
    fun `a cap's start handle moves its start`() {
        card(listOf(TimeCap(listOf(1), 840, 1320, 30)))
        tap(1, 16f)
        dragHandle(1, 14f, 15f)
        assertEquals(900, limit.caps.single().from)
    }

    @Test
    fun `a cap over allowed hours moves with its handle`() {
        card(listOf(TimeCap(listOf(1), 840, 1260, 30)), Schedule(mapOf(1 to listOf(TimeWindow(600, 1320)))))
        tap(1, 16f)
        dragHandle(1, 21f, 20f)
        assertEquals(1200, limit.caps.single().to)
    }

    @Test
    fun `the end handle on a cap's second day moves the end on each of its days`() {
        card(listOf(TimeCap(listOf(1, 2, 3), 840, 1320, 30)))
        tap(2, 16f)
        dragHandle(2, 22f, 21f)
        assertEquals(TimeCap(listOf(1, 2, 3), 840, 1260, 30), limit.caps.single())
    }

    @Test
    fun `the start handle on a cap's last day moves the start on each of its days`() {
        card(listOf(TimeCap(listOf(1, 2, 3), 840, 1320, 30)))
        tap(3, 16f)
        dragHandle(3, 14f, 15f)
        assertEquals(TimeCap(listOf(1, 2, 3), 900, 1320, 30), limit.caps.single())
    }

    @Test
    fun `a cap stops at its shortest length and says so once`() {
        card(listOf(TimeCap(listOf(1), 840, 1320, 30)))
        tap(1, 16f)
        // To 14:30, past the shortest length: a step longer than 30m, at 30m steps, is 60m.
        dragHandle(1, 22f, 14.5f)
        assertEquals(840 + 60, limit.caps.single().to)
        assertEquals(text(R.string.limit_editor_cap_too_long), snack())
    }

    @Test
    fun `a cap's end that stays longer than its amount says nothing`() {
        card(listOf(TimeCap(listOf(1), 840, 1320, 30)))
        tap(1, 16f)
        dragHandle(1, 22f, 18f)
        assertEquals(1080, limit.caps.single().to)
        assertNull(snack())
    }

    @Test
    fun `a cap's end dragged over the next day stays on its own day`() {
        card(listOf(TimeCap(listOf(1), 840, 1260, 30)))
        tap(1, 16f)
        dragHandle(1, 21f, 23f, toDay = 2)
        assertEquals(1380, limit.caps.single().to)
    }

    @Test
    fun `a cap past midnight has its end handle on the next day, and it moves there`() {
        card(listOf(TimeCap(listOf(1), 1260, 1500, 30)))
        tap(1, 22f)
        dragHandle(2, 1f, 2f)
        assertEquals(TimeCap(listOf(1), 1260, 1560, 30), limit.caps.single())
    }
}

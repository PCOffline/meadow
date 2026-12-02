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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.limits.GRID_HEIGHT
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** The drag step zooms the week grid (#248): 6 hours show at 5m, 12 at 10m, 18 at 15m, 24 at 30m. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class WeekCardZoomTest : ScreenTest() {
    private val weekdays = Schedule((1..5).associateWith { listOf(TimeWindow(600, 1320)) })
    private var limit by mutableStateOf(WeekLimit(weekdays, emptyList(), 30, 0, emptyMap()))
    private var step by mutableIntStateOf(30)
    private val snackbar = SnackbarHostState()

    private fun card(startStep: Int) {
        step = startStep
        compose.setContent {
            MeadowTheme(GardenTheme.MEADOW, DarkMode.LIGHT) {
                AppBackground {
                    CompositionLocalProvider(LocalSnackbar provides snackbar) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            WeekCard(limit, DayOfWeek.MONDAY, step, enabled = true, onChange = { limit = it }, onStep = { step = it }, onHelp = {})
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

    /** Picks [minutes] from the ruler's menu of drag steps. */
    private fun pickStep(minutes: Int) {
        compose.onNodeWithContentDescription(text(R.string.week_steps_now, "${step}m")).performClick()
        compose.onNode(hasText("${minutes}m")).performClick()
        compose.waitForIdle()
    }

    /** How many hours the grid shows at once: the whole day's height over the part that shows. */
    private fun hoursShown(): Int {
        val column = day(1).fetchSemanticsNode()
        val view = with(compose.density) { GRID_HEIGHT.toPx() }
        return (24 * view / column.size.height).roundToInt()
    }

    /** The minute in the middle of what shows. */
    private fun middleMinute(): Int {
        val column = day(1).fetchSemanticsNode()
        val scrolled = column.boundsInRoot.top - column.positionInRoot.y
        return ((scrolled + column.boundsInRoot.height / 2) / column.size.height * 1440).roundToInt()
    }

    @Test
    fun `each step on the ruler sets the hours the grid shows`() {
        card(startStep = 30)
        assertEquals(24, hoursShown())
        mapOf(5 to 6, 10 to 12, 15 to 18, 30 to 24).forEach { (minutes, hours) ->
            pickStep(minutes)
            assertEquals("At ${minutes}m", hours, hoursShown())
        }
    }

    @Test
    fun `a new step zooms around the middle of what shows`() {
        // 12 hours at 10m open an hour before the first stretch: 09:00 to 21:00, with 15:00 in the middle.
        card(startStep = 10)
        assertEquals(12, hoursShown())
        assertEquals(900.0, middleMinute().toDouble(), 10.0)
        pickStep(5)
        assertEquals(6, hoursShown())
        assertEquals(900.0, middleMinute().toDouble(), 10.0)
        // − and + zoom by hand, as before.
        compose.onNodeWithContentDescription(text(R.string.week_zoom_out)).performClick()
        compose.waitForIdle()
        assertEquals(12, hoursShown())
    }
}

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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.limits.WeekGridTouch
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.limits.GRID_HEIGHT
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.limits.WeekPlan
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek

/**
 * An exact time by drag (#246): a drag zooms the grid so that one step is 14dp, the edge moves by
 * how far the finger goes, and the grid zooms back when nothing is picked.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class WeekCardPrecisionTest : ScreenTest() {
    private var limit by mutableStateOf(WeekLimit(null, emptyList(), 30, 0, emptyMap()))
    private val snackbar = SnackbarHostState()
    private val touch by lazy { WeekGridTouch(compose, compose.density, 5, compose::waitForIdle) }

    private fun card() = compose.setContent {
        MeadowTheme(GardenTheme.MEADOW, DarkMode.LIGHT) {
            AppBackground {
                CompositionLocalProvider(LocalSnackbar provides snackbar) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        WeekCard(limit, DayOfWeek.MONDAY, 5, enabled = true, onChange = { limit = it }, onStep = {}, onHelp = {})
                    }
                }
            }
        }
    }

    /** How many hours the grid shows at once: the part that shows over the whole day's height. */
    private fun hoursShown(): Float {
        val column = touch.day(1).fetchSemanticsNode()
        return 24 * with(compose.density) { GRID_HEIGHT.toPx() } / column.size.height
    }

    /** The minute at the top of what shows. */
    private fun topMinute(): Int {
        val column = touch.day(1).fetchSemanticsNode()
        return ((column.boundsInRoot.top - column.positionInRoot.y) / column.size.height * 1440).toInt()
    }

    private fun windows(d: Int) = limit.schedule?.days?.get(d)

    @Test
    fun `at the 5m step, a drag lands on an exact time, and the grid zooms so a step is 14dp`() {
        card()
        assertEquals(6f, hoursShown(), 0.05f)
        // 08:55 to 12:00 is 37 steps: the finger goes as far as those take, wherever that ends on the grid.
        touch.draw(1, 8f + 55f / 60, 12f)
        assertEquals(listOf(TimeWindow(535, 720)), windows(1))
        assertEquals(WeekPlan.editingHours(5, GRID_HEIGHT.value), hoursShown(), 0.05f)
    }

    @Test
    fun `a start handle moves by one step, and the grid stays zoomed while the hours are picked`() {
        card()
        touch.draw(1, 8f + 55f / 60, 12f)
        touch.dragHandle(1, 8f + 55f / 60, 9f)
        assertEquals(listOf(TimeWindow(540, 720)), windows(1))
        assertEquals(WeekPlan.editingHours(5, GRID_HEIGHT.value), hoursShown(), 0.05f)
    }

    @Test
    fun `with nothing picked, the grid zooms back to the view before the drag`() {
        card()
        val before = topMinute()
        touch.draw(1, 9f, 10f)
        assertEquals(WeekPlan.editingHours(5, GRID_HEIGHT.value), hoursShown(), 0.05f)
        compose.onNodeWithContentDescription(text(R.string.week_let_go)).performClick()
        compose.waitForIdle()
        assertEquals(6f, hoursShown(), 0.05f)
        assertEquals(before.toDouble(), topMinute().toDouble(), 5.0)
    }

    @Test
    fun `a long press with no drag zooms back at once`() {
        card()
        touch.hold(1, 9f)
        assertEquals(6f, hoursShown(), 0.05f)
    }
}

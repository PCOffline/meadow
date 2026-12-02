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
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.limits.WeekGridTouch
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.capHoursText
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.daysText
import dev.pcoffline.meadow.ui.limits.WeekCard
import dev.pcoffline.meadow.ui.limits.WeekLimit
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * Caps over allowed hours (#241): a tap picks the hours under the finger first, then each cap,
 * then nothing. No dialog opens here, so the phone is tall.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class WeekCardCapLookTest : ScreenTest() {
    private val hours = Schedule(mapOf(1 to listOf(TimeWindow(600, 1320)), 7 to emptyList()))
    private val cap = TimeCap(listOf(1), 840, 1260, 30)
    private var limit by mutableStateOf(WeekLimit(hours, listOf(cap), 30, 0, emptyMap()))
    private val snackbar = SnackbarHostState()
    private val touch by lazy { WeekGridTouch(compose, compose.density, 30, compose::waitForIdle) }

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

    /** The action bar's title for Monday's hours, and for the cap. */
    private val mon get() = DayOfWeek.MONDAY.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    private val hoursBar get() = text(R.string.week_stretch, mon, clockText(600), mon, clockText(1320))
    private fun capBar(cap: TimeCap) = text(R.string.limit_cap, "30m", app.resources.capHoursText(cap), app.resources.daysText(cap.days)).replaceFirstChar { it.uppercase() }
    private val capBar get() = capBar(cap)

    @Test
    fun `taps over a cap pick the hours, then the cap, then nothing`() {
        card()
        touch.tap(1, 16f)
        compose.onNodeWithText(hoursBar).assertExists()
        touch.tap(1, 16f)
        compose.onNodeWithText(capBar).assertExists()
        compose.onNodeWithText(hoursBar).assertDoesNotExist()
        touch.tap(1, 16f)
        compose.onNodeWithText(capBar).assertDoesNotExist()
        compose.onNodeWithText(hoursBar).assertDoesNotExist()
        assertAccessible()
    }

    @Test
    fun `a tap where the picked cap isn't under the finger starts again from the hours`() {
        card()
        touch.tap(1, 16f)
        touch.tap(1, 16f)
        compose.onNodeWithText(capBar).assertExists()
        // 11:00 has Monday's hours but not the cap.
        touch.tap(1, 11f)
        compose.onNodeWithText(hoursBar).assertExists()
    }

    @Test
    fun `a cap on a resting day is picked at the first tap`() {
        limit = limit.copy(caps = listOf(TimeCap(listOf(7), 600, 840, 30)))
        card()
        touch.tap(7, 12f)
        compose.onNodeWithText(capBar(limit.caps.single())).assertExists()
    }
}

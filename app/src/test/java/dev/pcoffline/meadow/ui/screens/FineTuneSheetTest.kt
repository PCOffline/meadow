package dev.pcoffline.meadow.ui.screens

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.limits.FineTune
import dev.pcoffline.meadow.ui.limits.FineTuneSheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.text.DateFormatSymbols
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * Fine-tune (#242): typed times, − and + by the drag step, a hold that repeats, each problem that
 * keeps OK off, and the AM / PM switch on a 12-hour phone.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class FineTuneSheetTest : ScreenTest() {
    private var saved by mutableStateOf<FineTune?>(null)
    private var clockBefore: String? = null

    // The phone's clock style: 24-hour unless a test says otherwise. Put back after each test.
    @Before
    fun twentyFourHours() {
        clockBefore = Settings.System.getString(app.contentResolver, Settings.System.TIME_12_24)
        clock("24")
    }

    @After
    fun putBackClock() {
        clock(clockBefore)
    }

    private fun clock(style: String?) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, style)
    }

    private fun sheet(start: FineTune, step: Int = 10) = show { FineTuneSheet(start, DayOfWeek.MONDAY, step, onDismiss = {}) { saved = it } }

    private fun box(@androidx.annotation.StringRes name: Int) = compose.onNodeWithContentDescription(text(name))
    private fun type(@androidx.annotation.StringRes name: Int, value: String) = box(name).performTextReplacement(value)
    private fun dayName(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())

    @Test
    fun `a typed time keeps its minute, and OK saves it`() {
        sheet(FineTune(listOf(1), 600, 1080))
        type(R.string.fine_tune_from_minute, "07")
        node(R.string.action_ok).performClick()
        assertEquals(FineTune(listOf(1), 607, 1080), saved)
    }

    @Test
    fun `minus and plus land on the step first, then move a step`() {
        sheet(FineTune(listOf(1), 600, 1080), step = 10)
        type(R.string.fine_tune_from_minute, "07")
        box(R.string.fine_tune_from_later).performClick()
        box(R.string.fine_tune_from_hour).assertTextEquals("10")
        box(R.string.fine_tune_from_minute).assertTextEquals("10")
        box(R.string.fine_tune_from_earlier).performClick()
        box(R.string.fine_tune_from_earlier).performClick()
        box(R.string.fine_tune_from_minute).assertTextEquals("50")
        box(R.string.fine_tune_from_hour).assertTextEquals("09")
        node(R.string.action_ok).performClick()
        assertEquals(FineTune(listOf(1), 590, 1080), saved)
    }

    @Test
    fun `holding plus repeats after 450 ms, then every 90 ms`() {
        sheet(FineTune(listOf(1), 600, 1080), step = 10)
        compose.mainClock.autoAdvance = false
        box(R.string.fine_tune_to_later).performTouchInput { down(center) }
        // The press, then 450 ms, then 90 ms and 90 ms more: four steps of 10m.
        compose.mainClock.advanceTimeBy(450 + 90 + 90 + 10)
        box(R.string.fine_tune_to_later).performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        box(R.string.fine_tune_to_hour).assertTextEquals("18")
        box(R.string.fine_tune_to_minute).assertTextEquals("40")
    }

    @Test
    fun `a box that isn't a real time outlines it, says so and keeps OK off`() {
        sheet(FineTune(listOf(1), 600, 1080))
        type(R.string.fine_tune_from_hour, "25")
        node(R.string.fine_tune_real_time).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
        type(R.string.fine_tune_from_hour, "")
        node(R.string.fine_tune_real_time).assertExists()
        type(R.string.fine_tune_from_hour, "9")
        node(R.string.fine_tune_real_time).assertDoesNotExist()
        node(R.string.action_ok).assertIsEnabled()
    }

    @Test
    fun `no day chosen keeps OK off`() {
        sheet(FineTune(listOf(1), 600, 1080))
        compose.onNodeWithContentDescription(dayName(1)).performClick()
        node(R.string.fine_tune_pick_day).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
    }

    @Test
    fun `hours that end before they start, or at it, keep OK off, and 00 00 is midnight`() {
        sheet(FineTune(listOf(1), 600, 1080))
        type(R.string.fine_tune_to_hour, "09")
        node(R.string.schedule_bad_window).assertExists()
        node(R.string.fine_tune_end_next_day).assertDoesNotExist()
        node(R.string.action_ok).assertIsNotEnabled()
        type(R.string.fine_tune_to_hour, "00")
        type(R.string.fine_tune_to_minute, "00")
        node(R.string.fine_tune_ends_midnight).assertExists()
        node(R.string.action_ok).performClick()
        assertEquals(FineTune(listOf(1), 600, 1440), saved)
    }

    @Test
    fun `a cap that ends before it starts can end the next day, a day at most, and longer than its amount`() {
        sheet(FineTune(listOf(5), 1260, 1440, 30))
        type(R.string.fine_tune_to_hour, "01")
        node(R.string.fine_tune_cap_end_before).assertExists()
        node(R.string.fine_tune_end_next_day).performClick()
        node(R.string.fine_tune_ends_next_day, clockText(60)).assertExists()
        node(R.string.action_ok).assertIsEnabled()
        // Past its start on the next day, it would last more than a day.
        type(R.string.fine_tune_to_hour, "22")
        node(R.string.fine_tune_cap_day_at_most).assertExists()
        node(R.string.fine_tune_end_same_day).performClick()
        // 21:00 to 21:20 is shorter than its 30m.
        type(R.string.fine_tune_to_hour, "21")
        type(R.string.fine_tune_to_minute, "20")
        node(R.string.fine_tune_cap_longer).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
        assertNull(saved)
    }

    @Test
    fun `on a 12-hour phone, the hours go to 12 and AM or PM follows them`() {
        clock("12")
        sheet(FineTune(listOf(1), 600, 1080))
        val (am, _) = DateFormatSymbols.getInstance().amPmStrings
        box(R.string.fine_tune_from_hour).assertTextEquals("10")
        box(R.string.fine_tune_to_hour).assertTextEquals("6")
        // From is 10 AM, the only AM: PM makes it 10 PM, after 6 PM, so OK is off until To is 11 PM.
        compose.onNodeWithText(am).performClick()
        node(R.string.schedule_bad_window).assertExists()
        type(R.string.fine_tune_to_hour, "11")
        node(R.string.action_ok).performClick()
        assertEquals(FineTune(listOf(1), 1320, 1380), saved)
    }

    @Test
    fun `the sheet is accessible at large text`() {
        RuntimeEnvironment.setFontScale(1.5f)
        try {
            sheet(FineTune(listOf(5), 1260, 1500, 30))
            assertAccessible()
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}

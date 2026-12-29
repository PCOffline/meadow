package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.LocalAgesTo
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.home.GardenState
import dev.pcoffline.meadow.ui.opensAtText
import dev.pcoffline.meadow.ui.relativeTime
import dev.pcoffline.meadow.ui.requests.RequestCard
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A time of day that a screen names counts from [LocalNow]. The pull request pictures pin it, so
 * the same screen is the same picture on every run.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PinnedClockTest : ScreenTest() {
    private val threeHours = 3 * 60 * 60_000L
    private val morning = ZonedDateTime.of(2026, 1, 5, 9, 41, 0, 0, ZoneId.systemDefault())
    private val lateEvening = morning.withHour(23).withMinute(30)

    // Outside its hours, and allowed again in three hours.
    private val night = DemoGarden.tiktok.copy(usedTodayMs = 0, outsideHours = true, untilScheduleChangeMs = threeHours)

    private fun rest(now: ZonedDateTime) = show {
        CompositionLocalProvider(LocalNow provides { now }) { RestContent("demo.tiktok", DemoGarden.rest.copy(budget = night)) }
    }

    @Test
    fun `the rest screen names the opening time from the pinned clock`() {
        rest(morning)
        compose.onNodeWithText(opensAtText(threeHours, morning), substring = true).assertExists()
    }

    @Test
    fun `an opening time after midnight has its day, from the pinned clock`() {
        rest(lateEvening)
        // Tuesday, at half past two.
        compose.onNodeWithText(opensAtText(threeHours, lateEvening), substring = true).assertExists()
    }

    @Test
    fun `a flower card names the opening time from the pinned clock`() {
        show {
            CompositionLocalProvider(LocalNow provides { lateEvening }) {
                GardenContent(DemoGarden.robin, GardenState(listOf(night), loaded = true, essentialsReady = true))
            }
        }
        compose.onNodeWithText(opensAtText(threeHours, lateEvening), substring = true).assertExists()
    }

    @Test
    fun `an age counts to the pinned time, however long ago that was`() {
        val pinned = System.currentTimeMillis() - threeHours
        val asked = DemoGarden.askFromAna.copy(createdAtMillis = pinned - 4 * 60_000L)
        show { CompositionLocalProvider(LocalAgesTo provides { pinned }) { RequestCard(asked, DemoGarden.robin.uid) } }
        compose.onNodeWithText(relativeTime(app, asked.createdAtMillis, pinned)).assertExists()
        compose.onNodeWithText(relativeTime(app, asked.createdAtMillis)).assertDoesNotExist()
    }

    @Test
    fun `the garden names today from the pinned clock`() {
        show {
            CompositionLocalProvider(LocalNow provides { morning }) {
                GardenContent(DemoGarden.robin, GardenState(listOf(night), loaded = true, essentialsReady = true))
            }
        }
        // Monday, January 5, 2026, whatever day the test runs on.
        val today = morning.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Locale.getDefault()))
        compose.onNodeWithText(today).assertExists()
    }
}

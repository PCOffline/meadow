package dev.pcoffline.meadow.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import dev.pcoffline.meadow.ui.openTimeText
import dev.pcoffline.meadow.enforcement.OpenNow
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.Days
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.enforcement.RestState
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.ui.opensAtText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** What the rest screen says, by why the app rests or why it's open again. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class RestWordsTest : ScreenTest() {
    private val limit = AppLimit("demo.tiktok", "TikTok", 30, 0)
    private val minute = 60_000L

    private fun says(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `each reason reads as itself`() {
        var state by mutableStateOf(DemoGarden.rest.copy(budget = null))
        show { RestContent("demo.tiktok", state) }
        // Before its budget is read, the reason isn't known, so the screen gives none.
        assertTrue(says(text(R.string.rest_title, DemoGarden.rest.appName)))
        assertFalse(says(text(R.string.rest_body_generic)))

        // A week's limit used up.
        state = DemoGarden.rest.copy(budget = AppBudget(limit.copy(dailyMinutes = 0, weeklyMinutes = 120), 10 * minute, 120 * minute, 0, 0))
        assertTrue(says("You used the 2h you set for this week. TikTok opens again next week."))

        // Outside its hours, with no hours to come this week.
        state = DemoGarden.rest.copy(budget = AppBudget(limit, 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = null))
        assertTrue(says(text(R.string.rest_body_hours_closed, "TikTok")))

        // A Bumblebee said yes: open again, with time left.
        state = DemoGarden.rest.copy(budget = AppBudget(limit, 20 * minute, 20 * minute, 15, 15))
        assertTrue(says(text(R.string.rest_title_yes)))

        // An emergency unlock: open, and for how long.
        state = DemoGarden.rest.copy(budget = AppBudget(limit, 40 * minute, 40 * minute, 0, 0, emergencyUntilMillis = System.currentTimeMillis() + 15 * minute))
        assertTrue(says(text(R.string.rest_title_emergency)))
        assertAccessible()

        // A break (#215): how long it was used, and when it opens again.
        state = DemoGarden.rest.copy(
            budget = AppBudget(
                limit.copy(dailyMinutes = 60, breaks = Breaks(30, 60)), 30 * minute, 30 * minute, 0, 0,
                breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 60 * minute,
            ),
        )
        assertTrue(says(text(R.string.rest_title_break)))
        assertTrue(says("You used TikTok for 30m. TikTok rests until "))
        assertAccessible()
    }

    @Test
    fun `a used-up cap rests the app until its hours are next open`() {
        val now = ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, ZoneOffset.UTC)
        val capped = AppBudget(limit, 15 * minute, 15 * minute, 0, 0, capRemainingMs = 0, untilCapEndsMs = 240 * minute)
        var state by mutableStateOf(DemoGarden.rest.copy(budget = capped.copy(closedAfterRestMs = 180 * minute)))
        show { CompositionLocalProvider(LocalNow provides { now }) { RestContent("demo.tiktok", state) } }
        // The cap ends at 14:00, and the hours open at 17:00.
        assertTrue(says(text(R.string.rest_body_hours, "TikTok", opensAtText(420 * minute, now))))
        assertAccessible()
        // The hours are open when the cap ends.
        state = DemoGarden.rest.copy(budget = capped)
        assertTrue(says(text(R.string.rest_body_hours, "TikTok", opensAtText(240 * minute, now))))
        // Today's time is used, and the hours are closed tomorrow: it opens on Thursday at 9:00.
        state = DemoGarden.rest.copy(
            budget = AppBudget(limit, 30 * minute, 30 * minute, 0, 0, untilDayEndsMs = 840 * minute, closedAfterRestMs = 33 * 60 * minute),
        )
        assertTrue(says(text(R.string.rest_body_today_until, "30m", "TikTok", opensAtText(840 * minute + 33 * 60 * minute, now))))
    }

    @Test
    fun `a time approved ahead that comes first is when the app opens`() {
        val now = ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, ZoneOffset.UTC)
        val words = opensAtText(60 * minute, now)
        val used = AppBudget(limit, 30 * minute, 30 * minute, 0, 0, untilDayEndsMs = 840 * minute, untilWeekEndsMs = 3000 * minute, opensLaterInMs = 60 * minute)
        var state by mutableStateOf(DemoGarden.rest.copy(budget = used))
        show { CompositionLocalProvider(LocalNow provides { now }) { RestContent("demo.tiktok", state) } }
        assertTrue(says(text(R.string.rest_body_today_until, "30m", "TikTok", words)))
        state = DemoGarden.rest.copy(budget = used.copy(limit = limit.copy(weeklyMinutes = 30)))
        assertTrue(says(text(R.string.rest_body_week_until, "30m", "TikTok", words)))
        state = DemoGarden.rest.copy(budget = used.copy(usedTodayMs = 0, capRemainingMs = 0, untilCapEndsMs = 240 * minute))
        assertTrue(says(text(R.string.rest_body_hours, "TikTok", words)))
        // Today's time comes back first.
        state = DemoGarden.rest.copy(budget = used.copy(opensLaterInMs = 900 * minute))
        assertTrue(says(text(R.string.rest_body_today, "30m", "TikTok")))
    }

    @Test
    fun `signed out, the screen still rests the app, without asking anyone`() {
        show { RestContent("demo.tiktok", RestState(appName = "TikTok", budget = AppBudget(limit, 30 * minute, 30 * minute, 0, 0))) }
        assertTrue(says(text(R.string.rest_title, "TikTok")))
    }

    @Test
    fun `resting with Bumblebees, more time can be asked for, and Home leaves`() {
        var homes = 0
        val resting = RestState(
            appName = "TikTok", budget = AppBudget(limit, 30 * minute, 30 * minute, 0, 0), signedIn = true, hasBumblebees = true,
        )
        show { RestContent("demo.tiktok", resting, onHome = { homes++ }) }
        node(R.string.rest_home).performClick()
        assertEquals(1, homes)

        // Today's time is used, so the ask is for more today (#254).
        node(R.string.rest_ask_day).assertExists()
        node(R.string.rest_emergency).assertExists()
    }

    @Test
    fun `the ask and its yes name why the app rests (#254)`() {
        val now = System.currentTimeMillis()
        fun resting(budget: AppBudget) = RestState(appName = "TikTok", budget = budget, signedIn = true, hasBumblebees = true)
        var state by mutableStateOf(resting(AppBudget(limit, 30 * minute, 30 * minute, 0, 0)))
        show { RestContent("demo.tiktok", state) }
        node(R.string.rest_ask_day).assertExists()
        assertTrue(says("You used the 30m you set for today. TikTok opens again tomorrow."))

        // Today and the week are both used: the week ends last, so the ask is for it.
        val weekly = limit.copy(weeklyMinutes = 120)
        state = resting(AppBudget(weekly, 30 * minute, 120 * minute, 0, 0, untilDayEndsMs = 60 * minute, untilWeekEndsMs = 3000 * minute))
        node(R.string.rest_ask_week).assertExists()
        assertTrue(says(text(R.string.rest_body_week, "2h", "TikTok")))

        state = resting(AppBudget(limit, 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = 60 * minute))
        node(R.string.rest_ask_hours).assertExists()

        state = resting(AppBudget(limit, 10 * minute, 10 * minute, 0, 0, capRemainingMs = 0, untilCapEndsMs = 60 * minute))
        node(R.string.rest_ask_cap).assertExists()

        state = resting(AppBudget(limit.copy(breaks = Breaks(30, 60)), 10 * minute, 10 * minute, 0, 0, breakLeftMs = 0, breakUntilMillis = now + 60 * minute))
        node(R.string.rest_ask_break).assertExists()
        assertAccessible()

        // After a yes, the screen says what it gives, by the grant's reason.
        // 30m used of 30m, with 15m more: 15m left.
        val open = AppBudget(limit, 30 * minute, 30 * minute, 15, 15)
        fun yes(vararg reasons: RestReason) = resting(open).copy(grant = Grant("g", "demo.tiktok", 15, "2026-12-02", now, reasons.toList()))
        state = yes(RestReason.WEEK, RestReason.DAY)
        assertTrue(says(text(R.string.rest_body_yes_week, "15m")))
        state = yes(RestReason.DAY)
        assertTrue(says(text(R.string.rest_body_yes_day, "15m")))
        state = yes(RestReason.HOURS)
        assertTrue(says("TikTok is open for 15m."))
        state = yes(RestReason.BREAK)
        assertTrue(says("TikTok is open for 15m."))
        state = yes(RestReason.CAP).copy(budget = open.copy(untilCapEndsMs = 60 * minute))
        assertTrue(says(text(R.string.rest_body_yes_cap, "15m", "|").substringBefore("|")))
        state = yes(RestReason.CAP)
        assertTrue(says(text(R.string.rest_body_yes, "15m")))
        // A grant from before reasons.
        state = yes()
        assertTrue(says(text(R.string.rest_body_yes, "15m")))
        assertAccessible()
    }

    @Test
    fun `a yes while the screen is open opens the app again, and Open goes to it`() {
        val opened = mutableListOf<String>()
        var homes = 0
        var state by mutableStateOf(RestState(appName = "TikTok", budget = AppBudget(limit, 30 * minute, 30 * minute, 0, 0), signedIn = true))
        show { RestContent("demo.tiktok", state, onHome = { homes++ }, onOpen = { opened += it }) }
        assertTrue(says(text(R.string.rest_no_bees)))

        // A Bumblebee's yes arrives: the app is open again for its extra time.
        state = state.copy(budget = AppBudget(limit, 30 * minute, 30 * minute, 15, 15))
        compose.waitForIdle()
        node(R.string.rest_open, "TikTok").performClick()
        assertEquals(listOf("demo.tiktok"), opened)
        node(R.string.rest_home).performClick()
        assertEquals(1, homes)

        // Resting again, then an emergency unlock opens it without petals.
        state = state.copy(budget = AppBudget(limit, 30 * minute, 30 * minute, 0, 0))
        compose.waitForIdle()
        state = state.copy(budget = AppBudget(limit, 30 * minute, 30 * minute, 0, 0, emergencyUntilMillis = System.currentTimeMillis() + 15 * minute))
        compose.waitForIdle()
        assertTrue(says(text(R.string.rest_title_emergency)))
    }

    @Test
    fun `an app that opened by itself names no Bumblebee, and no time without an end`() {
        val hours = AppBudget(limit, 0, 0, 0, 0, untilScheduleChangeMs = 240 * minute)
        var state by mutableStateOf(DemoGarden.rest.copy(budget = hours, openedByItself = true))
        show { RestContent("demo.tiktok", state) }
        assertTrue(says(text(R.string.rest_title_open, "TikTok")))
        assertTrue(says("You can use TikTok for 30m."))
        assertFalse(says(text(R.string.rest_title_yes)))
        assertAccessible()

        // Nothing bounds the app now: only a cap at another time of the day limits it.
        val free = AppBudget(limit.copy(dailyMinutes = 0), 0, 0, 0, 0)
        state = DemoGarden.rest.copy(budget = free, openedByItself = true)
        assertTrue(says(text(R.string.rest_title_open, "TikTok")))
        assertFalse(says("You can use"))
        // After a yes too.
        state = DemoGarden.rest.copy(budget = free)
        assertTrue(says(text(R.string.rest_title_yes)))
        assertFalse(says("You have"))
    }

    @Test
    fun `an app whose limit was removed can be opened`() {
        val opened = mutableListOf<String>()
        show {
            RestContent("demo.tiktok", DemoGarden.rest.copy(budget = null, limitGone = true, openedByItself = true), onOpen = { opened += it })
        }
        assertTrue(says(text(R.string.rest_title_open, "TikTok")))
        assertFalse(says(text(R.string.rest_body_generic)))
        node(R.string.rest_open, "TikTok").performClick()
        assertEquals(listOf("demo.tiktok"), opened)
        assertAccessible()
    }

    @Test
    fun `until the account is read, the screen says nothing of who to ask`() {
        var state by mutableStateOf(RestState(appName = "TikTok", askKnown = false))
        show { RestContent("demo.tiktok", state) }
        assertTrue(says(text(R.string.rest_title, "TikTok")))
        assertFalse(says(text(R.string.rest_signed_out)))
        assertFalse(says(text(R.string.rest_no_bees)))
        node(R.string.rest_home).assertExists()
        node(R.string.rest_emergency).assertExists()
        state = state.copy(askKnown = true)
        assertTrue(says(text(R.string.rest_signed_out)))
    }

    @Test
    fun `a time approved ahead says when it opens, and then until when`() {
        val used = AppBudget(limit, 30 * minute, 30 * minute, 0, 0)
        val coming = OpenTime(Days.key(Days.today().plusDays(1)), 0, 180)
        var state by mutableStateOf(DemoGarden.rest.copy(budget = used.copy(opensLater = coming)))
        show { RestContent("demo.tiktok", state) }
        assertTrue(says("TikTok opens ${app.resources.openTimeText(coming)}"))
        assertAccessible()

        state = DemoGarden.rest.copy(budget = used.copy(open = OpenNow(endsInMs = 60 * minute)))
        assertTrue(says("TikTok is open until "))
        state = DemoGarden.rest.copy(budget = used.copy(open = OpenNow(endsInMs = 60 * minute, totalLeftMs = 40 * minute)))
        assertTrue(says(text(R.string.rest_body_yes_total, "40m", "|").substringBefore("|")))
    }
}

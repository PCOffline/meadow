package dev.pcoffline.meadow.ui.screens

import dev.pcoffline.meadow.ui.openTimeText
import dev.pcoffline.meadow.enforcement.OpenNow
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.Days
import android.app.Application
import dev.pcoffline.meadow.ui.components.ShareCommitment
import dev.pcoffline.meadow.R
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.home.GardenState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The flower cards side by side in the garden are the same height (#75). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class GardenTilesTest : ScreenTest() {
    private fun budget(pkg: String, name: String, bonus: Int = 0) = AppBudget(
        AppLimit(pkg, name, dailyMinutes = 60, weeklyMinutes = 0),
        usedTodayMs = 10 * 60_000L, usedWeekMs = 10 * 60_000L, bonusTodayMinutes = bonus, bonusWeekMinutes = 0,
    )

    private fun height(name: String) = compose.onNode(hasClickAction() and hasText(name, substring = true))
        .performScrollTo().fetchSemanticsNode().boundsInRoot.height

    @Test
    fun `with a photo, the greeting ends with your emoji`() {
        val robin = DemoGarden.robin.copy(avatar = DemoGarden.robin.avatar.copy(photoUrl = "https://example.invalid/robin.jpg"))
        show { GardenContent(robin, GardenState(loaded = true)) }
        compose.onNode(hasText("${robin.displayName}\u00A0${robin.avatar.emoji}", substring = true)).assertExists()
    }

    @Test
    fun `without a photo, the greeting has only your name`() {
        show { GardenContent(DemoGarden.robin, GardenState(loaded = true)) }
        compose.onNode(hasText("${DemoGarden.robin.displayName}\u00A0${DemoGarden.robin.avatar.emoji}", substring = true)).assertDoesNotExist()
    }

    @Test
    fun `a card with more to say is no taller than the one beside it`() {
        // Extra time adds a line to the first card only.
        val budgets = listOf(budget("demo.reader", "Reader", bonus = 15), budget("demo.tiktok", "TikTok"))
        show { GardenContent(DemoGarden.robin, GardenState(budgets = budgets, loaded = true)) }
        assertEquals(height("Reader"), height("TikTok"), 0.5f)
    }

    @Test
    fun `a long press on a card offers to share its saved limit, or to change it`() {
        val reader = budget("demo.reader", "Reader")
        val opened = mutableListOf<String>()
        show { GardenContent(DemoGarden.robin, GardenState(budgets = listOf(reader), loaded = true), onOpenLimit = { opened += it }) }
        try {
            compose.onNode(hasClickAction() and hasText("Reader", substring = true)).performScrollTo().performTouchInput { longClick() }
            node(R.string.limit_share).performClick()
            assertEquals(reader.limit, ShareCommitment.shared.value?.limit)
        } finally {
            ShareCommitment.close()
        }
        compose.onNode(hasClickAction() and hasText("Reader", substring = true)).performTouchInput { longClick() }
        node(R.string.limit_editor_existing).performClick()
        assertEquals(listOf("demo.reader"), opened)
        assertAccessible()
    }

    @Test
    fun `a screen reader can share a card's limit straight away`() {
        val reader = budget("demo.reader", "Reader")
        show { GardenContent(DemoGarden.robin, GardenState(budgets = listOf(reader), loaded = true)) }
        try {
            val card = compose.onNode(hasClickAction() and hasText("Reader", substring = true)).fetchSemanticsNode()
            val share = card.config[SemanticsActions.CustomActions].single { it.label == text(R.string.limit_share) }
            compose.runOnUiThread { share.action() }
            assertEquals(reader.limit, ShareCommitment.shared.value?.limit)
        } finally {
            ShareCommitment.close()
        }
    }

    @Test
    fun `a resting card says when the app opens, not when one of its limits ends`() {
        val minute = 60_000L
        fun budget(name: String, limit: AppLimit, today: Long, week: Long) =
            AppBudget(limit.copy(packageName = "demo.$name", appName = name), today, week, 0, 0, untilDayEndsMs = 300 * minute, untilWeekEndsMs = 3000 * minute)
        val daily = AppLimit("", "", 30, 0)
        val budgets = listOf(
            // Each of the three starts with "Resting until". The break ends before the hours start again.
            budget("Reader", daily, 10 * minute, 10 * minute)
                .copy(breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 10 * minute, closedAfterRestMs = 60 * minute),
            // Tomorrow has no hours.
            budget("News", daily, 30 * minute, 30 * minute).copy(closedAfterRestMs = 33 * 60 * minute),
            // Today's and the week's time are both used, today's by more.
            budget("Video", AppLimit("", "", 30, 120), 40 * minute, 120 * minute),
        )
        show { GardenContent(DemoGarden.robin, GardenState(budgets = budgets, loaded = true)) }
        compose.onAllNodes(hasText(text(R.string.garden_tile_resting_until, ""), substring = true)).assertCountEquals(3)
        compose.onAllNodes(hasText(text(R.string.garden_tile_resting_week), substring = true)).assertCountEquals(1)
        compose.onAllNodes(hasText(text(R.string.garden_tile_resting_today), substring = true)).assertCountEquals(0)
    }

    @Test
    fun `a resting card says when a time approved ahead opens the app first`() {
        val minute = 60_000L
        fun budget(name: String, limit: AppLimit) =
            AppBudget(limit.copy(packageName = "demo.$name", appName = name), 30 * minute, 30 * minute, 0, 0,
                untilDayEndsMs = 300 * minute, untilWeekEndsMs = 3000 * minute, opensLaterInMs = 5 * minute)
        val budgets = listOf(
            budget("Reader", AppLimit("", "", 30, 0)),
            budget("News", AppLimit("", "", 0, 30)),
            budget("Video", AppLimit("", "", 60, 0)).copy(breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 60 * minute),
        )
        show { GardenContent(DemoGarden.robin, GardenState(budgets = budgets, loaded = true)) }
        compose.onAllNodes(hasText(text(R.string.garden_tile_resting_until, ""), substring = true)).assertCountEquals(3)
    }

    @Test
    fun `an open card says the limit that rests the app next`() {
        val minute = 60_000L
        fun budget(name: String, daily: Int = 60) = AppBudget(AppLimit("demo.$name", name, daily, 0), 10 * minute, 10 * minute, 0, 0)
        val budgets = listOf(
            budget("Cap").copy(capRemainingMs = 5 * minute, untilCapEndsMs = 90 * minute, untilScheduleChangeMs = 600 * minute),
            budget("Hours").copy(untilScheduleChangeMs = 20 * minute),
            // Between uses, the day's time counts, not the time before a break.
            budget("Day").copy(breakLeftMs = 30 * minute),
            // Its caps are off now, and it has no other limit.
            budget("Free", daily = 0),
            // Extra time outside the hours, which start in an hour.
            budget("Extra", daily = 0).copy(outsideHours = true, outsideHoursAllowanceMs = 15 * minute, untilScheduleChangeMs = 60 * minute),
        )
        assertEquals(listOf(RestReason.CAP, RestReason.HOURS, RestReason.DAY, null, RestReason.HOURS), budgets.map { it.nextRest })
        show { GardenContent(DemoGarden.robin, GardenState(budgets = budgets, loaded = true)) }
        fun card(name: String, words: String) =
            compose.onNode(hasClickAction() and hasText(name) and hasText(words, substring = true)).performScrollTo().assertExists()
        card("Cap", text(R.string.garden_tile_left_cap, "5m", ""))
        card("Hours", text(R.string.garden_tile_open_until, ""))
        card("Day", text(R.string.garden_tile_left_today, "50m"))
        card("Free", text(R.string.garden_tile_open))
        card("Extra", text(R.string.garden_tile_left_today, "15m"))
        assertAccessible()
    }

    @Test
    fun `in a use a card says the time until a break, and on a break when it opens (#215)`() {
        val now = System.currentTimeMillis()
        val breaks = AppLimit("demo.reader", "Reader", 60, 0, breaks = Breaks(30, 60))
        val using = AppBudget(breaks, 10 * 60_000L, 10 * 60_000L, 0, 0, breakLeftMs = 12 * 60_000L, useStartedAt = now - 18 * 60_000L)
        val resting = AppBudget(
            breaks.copy(packageName = "demo.tiktok", appName = "TikTok"), 30 * 60_000L, 30 * 60_000L, 0, 0,
            breakLeftMs = 0, breakUntilMillis = now + 40 * 60_000L,
        )
        show { GardenContent(DemoGarden.robin, GardenState(budgets = listOf(using, resting), loaded = true)) }
        compose.onNode(hasText(text(R.string.garden_tile_until_break, "12m"))).performScrollTo().assertExists()
        // "On a break until 15:40 ☕": the time is 40 minutes from now.
        compose.onNode(hasText(text(R.string.garden_tile_on_break, "|").substringBefore("|"), substring = true)).assertExists()
        assertAccessible()
    }

    @Test
    fun `a card says when a time approved ahead starts, and while it is on, when it ends`() {
        val coming = OpenTime(Days.key(Days.today().plusDays(1)), 0, 180)
        val budgets = listOf(
            budget("demo.reader", "Reader").copy(opensLater = coming),
            budget("demo.tiktok", "TikTok").copy(open = OpenNow(endsInMs = 60 * 60_000L)),
            budget("demo.games", "Games").copy(open = OpenNow(endsInMs = 60 * 60_000L, totalLeftMs = 40 * 60_000L)),
        )
        show { GardenContent(DemoGarden.robin, GardenState(budgets = budgets, loaded = true)) }
        compose.onNode(hasText(text(R.string.garden_tile_opens_later, app.resources.openTimeText(coming)), substring = true)).performScrollTo().assertExists()
        compose.onNode(hasText(text(R.string.garden_tile_open_until, "|").substringBefore("|"), substring = true)).assertExists()
        compose.onNode(hasText(text(R.string.garden_tile_left_until, "40m", "|").substringBefore("|"), substring = true)).assertExists()
        assertAccessible()
    }
}

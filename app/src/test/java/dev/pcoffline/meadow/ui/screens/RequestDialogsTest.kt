package dev.pcoffline.meadow.ui.screens

import java.time.ZoneId
import dev.pcoffline.meadow.ui.openTimeText
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Breaks
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.requests.AskForTimeDialog
import dev.pcoffline.meadow.enforcement.AppBudget
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Answering a request, and asking for more time: the dialogs behind the request card. */
@RunWith(AndroidJUnit4::class)
// The default screen: under Robolectric, a dialog with a text field never falls idle at
// w411dp-h891dp-xxhdpi. On a phone it does, and the e2e journeys open these dialogs there.
@Config(application = Application::class)
class RequestDialogsTest : ScreenTest() {
    private fun request(
        requesterId: String = "sam",
        status: RequestStatus = RequestStatus.PENDING,
        minutes: Int = 30,
        usedMinutes: Int? = 29,
        allowedMinutes: Int? = 30,
    ) = LimitRequest(
        id = "r1", requesterId = requesterId, requesterName = "Sam", type = RequestType.EXTRA_TIME,
        packageName = "com.instagram.android", appName = "Instagram", minutes = minutes, dailyMinutes = 0, weeklyMinutes = 0,
        message = "Finishing a message to my sister", status = status, approverIds = listOf("bee"),
        decidedByName = null, decisionNote = null, dayKey = "2026-10-13", createdAtMillis = System.currentTimeMillis() - 60_000,
        usedMinutes = usedMinutes, allowedMinutes = allowedMinutes,
    )

    private fun chip(minutes: Int) = compose.onNode(isSelectable() and hasText(app.resources.minutesText(minutes)))

    private fun chipCount(minutes: Int) =
        compose.onAllNodes(isSelectable() and hasText(app.resources.minutesText(minutes))).fetchSemanticsNodes().size

    @Test
    fun `approving offers the time asked for, or less`() {
        show { RequestCard(request(minutes = 30), myUid = "bee") }
        node(R.string.request_say_yes).performClick()

        node(R.string.request_decide_yes_title, "Sam").assertExists()
        node(R.string.request_decide_less).assertExists()
        // 5, 10 and 15 minutes are less than the 30 asked for; 60 is more, so it isn't offered.
        listOf(5, 10, 15, 30).forEach { assertEquals("$it minutes", 1, chipCount(it)) }
        assertEquals(0, chipCount(60))
        chip(30).assertIsSelected()
        chip(10).performClick()
        chip(10).assertIsSelected()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `denying asks only for a kind word`() {
        show { RequestCard(request(), myUid = "bee") }
        node(R.string.request_not_today).performClick()

        node(R.string.request_decide_no_title).assertExists()
        node(R.string.request_decide_less).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("Not tonight")
        compose.onNode(hasSetTextAction()).assertTextContains("Not tonight")
        compose.onNode(hasText(text(R.string.action_send)) and hasClickAction()).assertIsEnabled()

        // Back leaves the request as it was, waiting for an answer.
        node(R.string.action_back).performClick()
        node(R.string.request_decide_no_title).assertDoesNotExist()
        node(R.string.request_say_yes).assertExists()
    }

    @Test
    fun `the day's use shows without an allowance too`() {
        show { RequestCard(request(usedMinutes = 45, allowedMinutes = null), myUid = "bee") }
        node(R.string.request_usage_no_allowance, app.resources.minutesText(45)).assertExists()
    }

    @Test
    fun `an expired question can be asked again, as it was`() {
        AppGraph.store.setLimits(listOf(AppLimit("com.instagram.android", "Instagram", 30, 0)))
        show { RequestCard(request(requesterId = "sam", status = RequestStatus.EXPIRED, minutes = 30), myUid = "sam") }
        node(R.string.request_ask_again).performClick()

        // Asked again, it is for what rests the app now: Instagram's daily limit (#254).
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.ask_title_day))).fetchSemanticsNodes().isNotEmpty() }
        chip(30).assertIsSelected()
        compose.onNode(hasSetTextAction()).assertTextContains("Finishing a message to my sister")
        // The app is known, so the dialog doesn't offer to pick another.
        compose.onNodeWithText("Instagram").assertDoesNotExist()
    }

    @Test
    fun `asking from the garden picks among the limits`() {
        AppGraph.store.setLimits(listOf(AppLimit("demo.reader", "Reader", 30, 0), AppLimit("demo.tiktok", "TikTok", 20, 0)))
        show { AskForTimeDialog(packageName = null, onDismiss = {}) }

        // The first limit is picked until another is.
        compose.onNode(isSelectable() and hasText("Reader")).assertIsSelected()
        compose.onNode(isSelectable() and hasText("TikTok")).performClick()
        compose.onNode(isSelectable() and hasText("TikTok")).assertIsSelected()
        chip(15).assertIsSelected()
        chip(60).performScrollTo().performClick()
        chip(60).assertIsSelected()
        // Sent once the budget is read: the ask is for what rests the app.
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.ask_title_day))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(text(R.string.action_send)) and hasClickAction()).assertIsEnabled()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `the ask's title and question name why the app rests (#254)`() {
        val limit = AppLimit("demo.tiktok", "TikTok", 30, 0)
        AppGraph.store.setLimits(listOf(limit))
        val minute = 60_000L
        var budget by mutableStateOf<AppBudget?>(null)
        var shown by mutableStateOf(0)
        show { key(shown) { AskForTimeDialog(packageName = "demo.tiktok", onDismiss = {}, budget = budget) } }
        // Until its budget is read, the ask is general, and it can't be sent: a yes must know what to raise.
        node(R.string.ask_how_much).assertExists()

        val cases = listOf(
            AppBudget(limit, 30 * minute, 30 * minute, 0, 0) to listOf(R.string.ask_title_day, R.string.ask_how_much),
            AppBudget(limit.copy(dailyMinutes = 0, weeklyMinutes = 60), 0, 60 * minute, 0, 0) to listOf(R.string.ask_title_week, R.string.ask_how_much),
            AppBudget(limit, 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = 60 * minute) to listOf(R.string.ask_title_hours, R.string.ask_how_long),
            AppBudget(limit, 0, 0, 0, 0, capRemainingMs = 0, untilCapEndsMs = 60 * minute) to listOf(R.string.ask_title_cap, R.string.ask_how_much),
            AppBudget(limit, 0, 0, 0, 0, breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 60 * minute) to
                listOf(R.string.ask_title_break, R.string.ask_open_for),
        )
        for ((b, words) in cases) {
            budget = b
            shown++
            compose.waitForIdle()
            words.forEach { node(it).assertExists() }
        }
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `with no limits there is nothing to ask about`() {
        AppGraph.store.setLimits(emptyList())
        var closed = false
        show { AskForTimeDialog(packageName = null, onDismiss = { closed = true }) }

        node(R.string.ask_no_limits).assertExists()
        compose.onNode(hasText(text(R.string.action_send)) and hasClickAction()).assertIsNotEnabled()
        node(R.string.action_cancel).performClick()
        assertEquals(true, closed)
    }

    /** At noon, both of the times that the form starts with are PM. */
    private fun showAtNoon(content: @Composable () -> Unit) {
        val noon = Days.today().atTime(12, 0).atZone(ZoneId.systemDefault())
        show { CompositionLocalProvider(LocalNow provides { noon }, content = content) }
    }

    private fun askLater() {
        AppGraph.store.setLimits(listOf(AppLimit("demo.tiktok", "TikTok", 20, 0)))
        showAtNoon { AskForTimeDialog(packageName = "demo.tiktok", onDismiss = {}) }
        node(R.string.ask_when_later).performScrollTo().performClick()
        node(R.string.ask_title_later).assertExists()
    }

    private fun type(name: Int, value: String) = compose.onNodeWithContentDescription(text(name)).performScrollTo().performTextReplacement(value)
    private fun send() = compose.onNode(hasText(text(R.string.action_send)) and hasClickAction())
    private fun tap(name: Int) = node(name).performScrollTo().performClick()

    @Test
    fun `Later asks for a day and hours, and says what stops it`() {
        askLater()
        send().assertIsEnabled()
        assertAccessible(requireHeading = false)

        // Tomorrow from 11:00 to 10:00 ends the day after, on a 12-hour phone and a 24-hour one.
        tap(R.string.ask_day_tomorrow)
        type(R.string.fine_tune_from_hour, "11")
        type(R.string.fine_tune_from_minute, "00")
        type(R.string.fine_tune_to_hour, "10")
        type(R.string.fine_tune_to_minute, "00")
        compose.onNode(hasText(text(R.string.ask_open_length, "23h"), substring = true)).assertExists()
        send().assertIsEnabled()

        type(R.string.fine_tune_to_hour, "77")
        node(R.string.fine_tune_real_time).assertExists()
        send().assertIsNotEnabled()
        type(R.string.fine_tune_to_hour, "11")
        node(R.string.schedule_bad_window).assertExists()
        // + moves the end on by 15 minutes.
        compose.onNodeWithContentDescription(text(R.string.fine_tune_to_later)).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.ask_open_length, "15m"), substring = true)).assertExists()
        send().assertIsEnabled()

        // Now is as it was.
        tap(R.string.ask_when_now)
        node(R.string.ask_title_later).assertDoesNotExist()
    }

    @Test
    fun `a tap on a switch leaves the time's box, so the keyboard doesn't hide the amounts`() {
        askLater()
        type(R.string.fine_tune_to_hour, "3")
        val hour = compose.onNodeWithContentDescription(text(R.string.fine_tune_to_hour))
        hour.assertIsFocused()
        tap(R.string.breaks_title)
        hour.assertIsNotFocused()
    }

    @Test
    fun `a time to come can have a total and breaks of its own`() {
        askLater()
        tap(R.string.ask_day_tomorrow)
        tap(R.string.ask_total)
        // Half of the hour that it starts with.
        compose.onNodeWithContentDescription("${text(R.string.ask_total_at_most)} 30m").performScrollTo().performClick()
        compose.onNode(hasText("15m") and isSelectable()).performClick()
        node(R.string.action_ok).performClick()
        compose.onNodeWithContentDescription("${text(R.string.ask_total_at_most)} 15m").assertExists()
        tap(R.string.breaks_title)
        compose.onNodeWithContentDescription("${text(R.string.breaks_after)} 30m").assertExists()
        compose.onNodeWithContentDescription("${text(R.string.breaks_rest)} 15m").assertExists()

        // Made shorter than its total, it can't be sent.
        repeat(3) { compose.onNodeWithContentDescription(text(R.string.fine_tune_to_earlier)).performScrollTo().performClick() }
        node(R.string.ask_total_too_long, "15m").assertExists()
        send().assertIsNotEnabled()
    }

    @Test
    fun `a time that has passed can move to tomorrow, and one that is open already can't be asked for`() {
        val tomorrow = Days.key(Days.today().plusDays(1))
        AppGraph.store.setLimits(listOf(AppLimit("demo.tiktok", "TikTok", 20, 0)))
        AppGraph.store.setGrants(listOf(Grant("g", "demo.tiktok", 0, tomorrow, open = OpenTime(tomorrow, 11 * 60, 60))))
        showAtNoon { AskForTimeDialog(packageName = "demo.tiktok", onDismiss = {}, initialOpen = OpenTime(tomorrow, 10 * 60, 30)) }
        // The same hours again have passed today, so it starts on tomorrow.
        compose.onNode(isSelectable() and hasText(text(R.string.ask_day_tomorrow))).assertIsSelected()
        tap(R.string.ask_day_today)
        node(R.string.ask_passed, clockText(10 * 60)).assertExists()
        send().assertIsNotEnabled()
        tap(R.string.ask_to_tomorrow)
        send().assertIsEnabled()
        type(R.string.fine_tune_to_minute, "00")
        type(R.string.fine_tune_to_hour, "11")
        send().assertIsEnabled()
        type(R.string.fine_tune_to_minute, "15")
        node(R.string.ask_already_open, "TikTok").assertExists()
        send().assertIsNotEnabled()
    }

    @Test
    fun `a Bumblebee sees a time to come with its rules, and can approve an earlier end`() {
        val open = OpenTime(Days.key(Days.today().plusDays(2)), 0, 180, 60, Breaks(30, 15))
        val asked = request(minutes = 180).copy(type = RequestType.OPEN_LATER, open = open)
        var shown by mutableStateOf(asked)
        show { RequestCard(shown, myUid = "bee") }
        compose.onNodeWithText("Instagram open ${app.resources.openTimeText(open)}").assertExists()
        node(R.string.request_open_total, "1h").assertExists()
        node(R.string.request_open_breaks, "30m", "15m").assertExists()

        node(R.string.request_say_yes).performClick()
        node(R.string.request_decide_less).assertExists()
        for (end in listOf(30, 60, 120, 180)) {
            compose.onNode(isSelectable() and hasText(text(R.string.request_decide_until, clockText(end)))).assertExists()
        }
        compose.onNode(isSelectable() and hasText(text(R.string.request_decide_until, clockText(180)))).assertIsSelected()
        compose.onNode(isSelectable() and hasText(text(R.string.request_decide_until, clockText(60)))).performScrollTo().performClick().assertIsSelected()
        assertAccessible(requireHeading = false)
        node(R.string.action_back).performClick()

        // Without rules of its own, the card says that nothing holds it back.
        shown = asked.copy(open = open.copy(totalMinutes = null, breaks = null))
        node(R.string.request_open_free).assertExists()
    }
}

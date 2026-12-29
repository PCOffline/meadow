package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.OpenNow
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.pictures.Device
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.home.GardenState
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Test

/**
 * Ask ahead of time: Later in the ask opens an app in a time to come, whatever its limit holds
 * back, with a total and breaks of its own when the person wants them.
 */
class OpenLaterStory : Story("Ask ahead of time for an app to open") {
    private enum class Where { REST, REQUEST, GARDEN }

    private val pkg = "demo.youtube"
    private val minute = 60_000L
    private val limit = AppLimit(pkg, "YouTube", 60, 0)
    private val used = AppBudget(limit, 60 * minute, 60 * minute, 0, 0)
    private var where by mutableStateOf(Where.REST)
    private var budget by mutableStateOf(used)

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun tap(id: Int) = compose.onNode(hasText(text(id)) and hasAnyAncestor(isDialog())).performScrollTo().performClick()
    private fun type(id: Int, value: String) = compose.onNode(hasContentDescription(text(id))).performScrollTo().performTextReplacement(value)
    private fun showAmount(id: Int) = compose.onNode(hasContentDescription(text(id), substring = true)).performScrollTo()
    private fun garden(next: AppBudget) = compose.runOnIdle {
        budget = next
        where = Where.GARDEN
    }

    @Test
    fun story() {
        val night = OpenTime(Days.key(Device.now.toLocalDate().plusDays(1)), 0, 180, 60, Breaks(30, 15))
        val asked = DemoGarden.askFromAna.copy(
            type = RequestType.OPEN_LATER, packageName = pkg, appName = "YouTube", minutes = night.minutes, message = "The final is on then",
            usedMinutes = 60, allowedMinutes = 60, open = night,
        )
        val limits = AppGraph.store.limits.value
        AppGraph.store.setLimits(listOf(limit))
        try {
            show(firstCaption = "YouTube used its time for today, and the final is on tomorrow night.") {
                Box(Modifier.statusBarsPadding()) {
                    when (where) {
                        Where.REST -> RestContent(pkg, DemoGarden.rest.copy(appName = "YouTube", budget = budget))
                        Where.REQUEST -> RequestCard(asked, DemoGarden.robin.uid, Modifier.padding(20.dp))
                        Where.GARDEN -> GardenContent(DemoGarden.robin, GardenState(budgets = listOf(budget, DemoGarden.tiktok), essentialsReady = true, loaded = true))
                    }
                }
            }
            step("Tap the ask. Now asks for more time now, as before.") { compose.onNodeWithText(text(R.string.rest_ask_day)).performScrollTo().performClick() }
            step("Tap Later: choose a day and hours. It starts with the next full hour.") { tap(R.string.ask_when_later) }
            step("Type a start at midnight: today's has passed, so the ask can't go.") {
                type(R.string.fine_tune_from_hour, if (android.text.format.DateFormat.is24HourFormat(compose.activity)) "00" else "12")
                type(R.string.fine_tune_to_hour, "3")
            }
            step("One tap changes it to tomorrow. It opens for 3h.") {
                tap(R.string.ask_to_tomorrow)
                compose.onNode(hasText(text(R.string.ask_open_length, "3h"), substring = true)).performScrollTo()
            }
            step("With both switches off, nothing holds YouTube back then. Turn on Limit the time for a total of 1h.") {
                tap(R.string.ask_total)
                showAmount(R.string.ask_total_at_most)
            }
            step("Turn on Breaks for rests in that time.") {
                tap(R.string.breaks_title)
                showAmount(R.string.breaks_rest)
            }
            step("On the Bumblebee's phone, the request says when, and with what rules.") {
                compose.onNode(hasText(text(R.string.action_cancel)) and hasAnyAncestor(isDialog())).performClick()
                compose.runOnIdle { where = Where.REQUEST }
            }
            step("Tap Approve: the Bumblebee can choose an earlier end.") {
                compose.onNodeWithText(text(R.string.request_say_yes)).performClick()
                compose.onNode(hasText(text(R.string.request_decide_until, clockText(120)))).performScrollTo().performClick()
            }
            step("Approved: the garden says when YouTube opens.") {
                compose.onNodeWithText(text(R.string.action_back)).performClick()
                garden(used.copy(opensLater = night))
            }
            step("The rest screen says it too.") { compose.runOnIdle { where = Where.REST } }
            step("In that time YouTube is open, with the day's time used. It says what is left of the total.") {
                garden(used.copy(open = OpenNow(endsInMs = 120 * minute, totalLeftMs = 40 * minute, usedMs = 20 * minute, breaks = night.breaks)))
            }
            step("On its break it rests.") {
                garden(
                    used.copy(
                        open = OpenNow(endsInMs = 120 * minute, totalLeftMs = 30 * minute, usedMs = 30 * minute, breaks = night.breaks),
                        breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 15 * minute,
                    ),
                )
            }
            step("With no total and no breaks, it is open until the end.") { garden(used.copy(open = OpenNow(endsInMs = 120 * minute))) }
        } finally {
            AppGraph.store.setLimits(limits)
        }
    }
}

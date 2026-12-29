package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.pictures.Device
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.home.GardenState
import org.junit.Test

/**
 * The rest screen and the garden say when a resting app opens again: when its last rest ends, or
 * at the next start of the allowed hours when they are closed then.
 */
class RestUntilOpenStory : Story("A resting app says when it really opens") {
    private val minute = 60_000L
    private val limit = AppLimit("demo.youtube", "YouTube", 60, 300, breaks = Breaks(30, 60))

    // The story's clock says 09:41 (Device.now), and the day ends that much later. The captions
    // name no time: the phone says it in its own clock style.
    private fun budget(usedToday: Long, usedWeek: Long = 100 * minute) =
        AppBudget(limit, usedToday, usedWeek, 0, 0, untilDayEndsMs = untilClock(24), untilWeekEndsMs = untilClock(24 * 4))
    private fun untilClock(hour: Int) = (hour * 60 - (9 * 60 + 41)) * minute

    // The cap ends at 14:00, and the hours start again at 17:00.
    private val cap = budget(15 * minute).copy(capRemainingMs = 0, untilCapEndsMs = untilClock(14), closedAfterRestMs = 3 * 60 * minute)
    private var shown by mutableStateOf(cap)
    private var garden by mutableStateOf(false)

    private fun rest(budget: AppBudget) = compose.runOnIdle {
        shown = budget
        garden = false
    }

    @Test
    fun story() {
        show(firstCaption = "The cap is used, and the hours end with it. The screen says when the next hours start.") {
            if (garden) {
                GardenContent(DemoGarden.robin, GardenState(listOf(shown), loaded = true, essentialsReady = true))
            } else {
                Box(Modifier.statusBarsPadding()) { RestContent("demo.youtube", DemoGarden.rest.copy(appName = "YouTube", budget = shown)) }
            }
        }
        step("The garden says the same time.") { compose.runOnIdle { garden = true } }
        step("When the hours are open after the cap, the screen still says when the cap ends.") { rest(cap.copy(closedAfterRestMs = 0)) }
        step("A Bumblebee approved a time that starts before the cap ends: the screen says when that time starts.") {
            rest(cap.copy(opensLater = OpenTime(Days.key(Device.now.toLocalDate()), 11 * 60, 60), opensLaterInMs = untilClock(11)))
        }
        step("The garden says the same start.") { compose.runOnIdle { garden = true } }
        step("The hours end during a break: the screen says when the next hours start.") {
            rest(budget(30 * minute).copy(breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 60 * minute, closedAfterRestMs = 3 * 60 * minute))
        }
        step("The garden says the same time.") { compose.runOnIdle { garden = true } }
        step("Today's time is used, and tomorrow has no hours: the screen says the day that it opens.") {
            rest(budget(60 * minute).copy(closedAfterRestMs = 33 * 60 * minute))
        }
        step("The garden says the same day.") { compose.runOnIdle { garden = true } }
        step("Today's and the week's time are both used: the garden says next week.") {
            compose.runOnIdle { shown = budget(70 * minute, usedWeek = 300 * minute) }
        }
        step("An open app with a cap: the garden says the time left in the cap, not in the day.") {
            compose.runOnIdle { shown = cap.copy(capRemainingMs = 5 * minute, untilScheduleChangeMs = untilClock(14)) }
        }
        step("The hours end before the day's time does: the garden says when they end.") {
            compose.runOnIdle { shown = budget(5 * minute).copy(untilScheduleChangeMs = 20 * minute) }
        }
        step("An app with only an evening cap, in the morning: nothing limits it now.") {
            val evening = TimeCap((1..7).toList(), 18 * 60, 22 * 60, 30)
            compose.runOnIdle { shown = AppBudget(AppLimit("demo.youtube", "YouTube", 0, 0, caps = listOf(evening)), 5 * minute, 5 * minute, 0, 0) }
        }
        try {
            step("The cap is almost used, and the hours end with it: the reminder says when the next hours start.") {
                // A string, not Manifest.permission.POST_NOTIFICATIONS: that constant is newer than minSdk.
                Device.shell("pm grant ${compose.activity.packageName} android.permission.POST_NOTIFICATIONS")
                AppGraph.notifier.maybeWarn(cap.copy(capRemainingMs = 9 * minute), Device.now)
                Device.shell("cmd statusbar expand-notifications")
                // The shade is Android's, so Compose doesn't wait for it.
                Thread.sleep(SHADE_MS)
            }
        } finally {
            Device.shell("cmd statusbar collapse")
        }
    }

    private companion object {
        /** Longer than the notification shade takes to open. */
        const val SHADE_MS = 2_000L
    }
}

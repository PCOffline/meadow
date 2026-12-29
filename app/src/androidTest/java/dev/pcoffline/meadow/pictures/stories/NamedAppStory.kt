package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.OpenNow
import dev.pcoffline.meadow.enforcement.PhoneMaker
import dev.pcoffline.meadow.enforcement.ProtectionState
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.setup.TroubleshootContent
import org.junit.Test

/** Each text that said "It opens" or "It stays" names the app or the thing (#322). */
class NamedAppStory : Story("The rest screen names the app that opens again") {
    private val minute = 60_000L
    private val limit = AppLimit("demo.youtube", "YouTube", 60, 300)
    private val used = AppBudget(limit, 60 * minute, 60 * minute, 0, 0)
    private var budget by mutableStateOf<AppBudget?>(used)

    @Test
    fun story() {
        val steps = PhoneMaker.steps(compose.activity, PhoneMaker.Brand.SAMSUNG)
        show(firstCaption = "Today's time is used: YouTube opens again tomorrow.") {
            val shown = budget
            if (shown == null) {
                TroubleshootContent(
                    ProtectionState(true, true, true, true, true, batteryUnrestricted = true, notificationListener = true),
                    steps, hasLimitedApps = true,
                )
            } else {
                Box(Modifier.statusBarsPadding()) {
                    key(shown) { RestContent(limit.packageName, DemoGarden.rest.copy(appName = "YouTube", budget = shown)) }
                }
            }
        }
        fun rest(caption: String, next: AppBudget) = step(caption) { compose.runOnIdle { budget = next } }
        rest("The week's time is used: YouTube opens again next week.", used.copy(usedWeekMs = 300 * minute, untilDayEndsMs = 60 * minute, untilWeekEndsMs = 3000 * minute))
        rest(
            "On a break: the screen says when YouTube opens again.",
            used.copy(
                limit = limit.copy(breaks = Breaks(45, 30)), usedTodayMs = 45 * minute, usedWeekMs = 45 * minute,
                breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 30 * minute,
            ),
        )
        rest("A time approved ahead: a line says when YouTube opens.", used.copy(opensLater = OpenTime(Days.key(Days.today().plusDays(1)), 9 * 60, 12 * 60)))
        rest("In that time: YouTube is open, and until when.", used.copy(open = OpenNow(endsInMs = 60 * minute)))
        step("Troubleshoot: the report stays on this phone.") {
            compose.runOnIdle { budget = null }
            compose.onNodeWithText(compose.activity.getString(R.string.trouble_report_body)).performScrollTo()
        }
    }
}

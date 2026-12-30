package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.showcase.DemoGarden
import org.junit.Test

/** The rest screen says why an app is open again: a Bumblebee's yes, or the end of its rest or limit. */
class OpensByItselfStory : Story("The rest screen says why an app is open again") {
    private val minute = 60_000L
    private val limit = AppLimit("demo.youtube", "YouTube", 60, 0)
    private val closed = AppBudget(limit, 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = 60 * minute)
    private val resting = DemoGarden.rest.copy(appName = "YouTube", budget = closed)
    private var shown by mutableStateOf(resting.copy(budget = null, askKnown = false))

    @Test
    fun story() {
        show(firstCaption = "The first moment of the screen: only what Meadow knows. No reason yet, and nothing says to sign in.") {
            Box(Modifier.statusBarsPadding()) { RestContent("demo.youtube", shown) }
        }
        step("Then the screen says when the app opens, and offers to ask.") { compose.runOnIdle { shown = resting } }
        step("The hours start. The app opened by itself, so no Bumblebee is named.") {
            compose.runOnIdle { shown = resting.copy(budget = closed.copy(outsideHours = false, untilScheduleChangeMs = 240 * minute), openedByItself = true) }
        }
        step("A Bumblebee approved removing the limit: the app is open, with no time to count.") {
            compose.runOnIdle { shown = resting.copy(budget = null, limitGone = true, openedByItself = true) }
        }
        step("A Bumblebee approved extra time: the screen still says so.") {
            compose.runOnIdle {
                shown = resting.copy(
                    budget = closed.copy(outsideHoursAllowanceMs = 15 * minute),
                    grant = Grant("g", "demo.youtube", 15, "", 0L, listOf(RestReason.HOURS)),
                )
            }
        }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.home.GardenState
import org.junit.Test

/** After a used-up cap, the rest screen and the garden say when the allowed hours are next open. */
class CapThenClosedHoursStory : Story("A used cap says when the app really opens") {
    private val minute = 60_000L

    // The story's clock says 09:41 (Device.now). The cap and the hours end at 14:00, and the next
    // hours start at 17:00. The captions name no time: the phone says it in its own clock style.
    private val closedAfter = AppBudget(
        AppLimit("demo.youtube", "YouTube", 60, 0), 15 * minute, 15 * minute, 0, 0,
        capRemainingMs = 0, untilCapEndsMs = (14 * 60 - (9 * 60 + 41)) * minute, closedAfterCapMs = 3 * 60 * minute,
    )
    private var budget by mutableStateOf(closedAfter)
    private var garden by mutableStateOf(false)

    @Test
    fun story() {
        show(firstCaption = "The cap is used, and the hours end with it. The screen says when the next hours start.") {
            if (garden) {
                GardenContent(DemoGarden.robin, GardenState(listOf(budget), loaded = true, essentialsReady = true))
            } else {
                Box(Modifier.statusBarsPadding()) { RestContent("demo.youtube", DemoGarden.rest.copy(appName = "YouTube", budget = budget)) }
            }
        }
        step("The garden says the same time.") { compose.runOnIdle { garden = true } }
        step("When the hours are open after the cap, the screen still says when the cap ends.") {
            compose.runOnIdle {
                garden = false
                budget = closedAfter.copy(closedAfterCapMs = 0)
            }
        }
    }
}

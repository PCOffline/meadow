package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test

/** The guide's "Tap a day" (#252): the day names, a finger that taps Saturday, and the day's bar. */
class GuideTapADayStory : Story("The guide shows a tap on a day") {
    private val pkg = "demo.youtube"

    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun story() {
        AppGraph.store.setWeekGuideSeen()
        val hours = Schedule((1..5).associateWith { listOf(TimeWindow(600, 1320)) })
        show(firstCaption = "Weekdays 10:00–22:00.") {
            Column(Modifier.statusBarsPadding()) {
                BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                LimitEditor(
                    pkg,
                    LimitEditorState(existing = AppLimit(pkg, "YouTube", dailyMinutes = 30, weeklyMinutes = 0, schedule = hours), appName = "YouTube", loaded = true),
                    onDone = {},
                )
            }
        }
        step("Tap the question mark: the guide opens on its first step.") {
            compose.onNodeWithContentDescription(text(R.string.week_help)).performScrollTo().performClick()
        }
        step("Next, and Next again: Tap a day. The day names are over the week, and a finger comes in.") {
            compose.onNodeWithText(text(R.string.guide_next)).performClick()
            compose.onNodeWithText(text(R.string.guide_next)).performClick()
        }
        // A moment later in the 4-second loop: the tap has picked Saturday.
        step("The finger taps Saturday's name. The name and the column are picked, and Saturday's bar slides in.") {
            Thread.sleep(1_800)
        }
    }
}

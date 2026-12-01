package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Midnight on the week (#247): hours stay on their day, and a cap goes past midnight only on purpose. */
class MidnightStory : Story("Hours stay on their day; a cap goes past midnight only on purpose") {
    private val pkg = "demo.youtube"

    private fun text(id: Int) = compose.activity.getString(id)
    private fun full(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())

    /** [day]'s column in the grid. */
    private fun column(day: Int) = compose.onNode(hasContentDescription("${full(day)}.", substring = true))

    @Test
    fun story() {
        // The whole day shows at once with 30-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        // Friday 20:00 to 02:00 as saved before: Friday's hours to 24:00 and Saturday's from 00:00.
        val hours = Schedule(mapOf(5 to listOf(TimeWindow(1200, 1440)), 6 to listOf(TimeWindow(0, 120), TimeWindow(600, 1320))))
        val cap = TimeCap(listOf(1), 1260, 1440, 30)
        try {
            show(firstCaption = "Friday's hours to 24:00 and Saturday's from 00:00 are a stretch on each day.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                    LimitEditor(
                        pkg,
                        LimitEditorState(
                            existing = AppLimit(pkg, "YouTube", dailyMinutes = 30, weeklyMinutes = 0, schedule = hours, caps = listOf(cap)),
                            appName = "YouTube",
                            loaded = true,
                        ),
                        onDone = {},
                    )
                }
            }
            step("Tap Friday's hours, and drag the end handle over Saturday. It stops at 24:00.") {
                column(5).performScrollTo().performTouchInput { click(Offset(center.x, height * 22f / 24f)) }
                val shift = column(6).fetchSemanticsNode().boundsInRoot.center.x - column(5).fetchSemanticsNode().boundsInRoot.center.x
                column(5).performTouchInput {
                    down(Offset(center.x, height * 23.9f / 24f))
                    moveTo(Offset(center.x, height * 21f / 24f))
                    moveTo(Offset(center.x + shift, height * 25f / 24f))
                    up()
                }
            }
            step("Tap Monday's cap, from 21:00 to 24:00: it has Past midnight.") {
                column(1).performScrollTo().performTouchInput { click(Offset(center.x, height * 22.5f / 24f)) }
            }
            step("Past midnight: the cap ends at 01:00 on Tuesday, and its end handle is there.") {
                compose.onNodeWithText(text(R.string.week_past_midnight)).performScrollTo().performClick()
            }
            step("End at midnight brings it back to 24:00.") {
                compose.onNodeWithText(text(R.string.week_end_at_midnight)).performScrollTo().performClick()
            }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

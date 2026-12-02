package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.limits.WeekGridTouch
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test

/** Fine-tune (#242): type a time, step it with − and +, and see what keeps OK off. */
class FineTuneStory : Story("Fine-tune: type a time, or step it") {
    private val pkg = "demo.youtube"
    private val touch by lazy { WeekGridTouch(compose, compose.density, 30, compose::waitForIdle) }

    private fun text(id: Int) = compose.activity.getString(id)
    private fun box(id: Int) = compose.onNodeWithContentDescription(text(id))
    private fun tapText(id: Int) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    @Test
    fun story() {
        // The whole day shows at once with 30-minute steps: − and + move by 30m. Put back at the end.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        val hours = Schedule((1..5).associateWith { listOf(TimeWindow(600, 1320)) })
        val cap = TimeCap(listOf(1), 1260, 1440, 30)
        try {
            show(firstCaption = "Weekdays 10:00–22:00, and a cap on Monday from 21:00 to 24:00.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                    LimitEditor(
                        pkg,
                        LimitEditorState(existing = AppLimit(pkg, "YouTube", dailyMinutes = 30, weeklyMinutes = 0, schedule = hours, caps = listOf(cap)), appName = "YouTube", loaded = true),
                        onDone = {},
                    )
                }
            }
            step("Tap Tuesday's hours, then Fine-tune: the days, then From and To, each with − and +, and AM or PM.") {
                touch.tap(2, 14f)
                tapText(R.string.week_fine_tune)
            }
            step("Type 07 in From's minute: 10:07 AM. A typed time keeps its minute.") { box(R.string.fine_tune_from_minute).performTextReplacement("07") }
            step("Tap + by From: it lands on the 30m step, at 10:30 AM.") { box(R.string.fine_tune_from_later).performClick() }
            step("Type 25 in To's hour: that isn't a real time, so the boxes are outlined in red and OK is off.") { box(R.string.fine_tune_to_hour).performTextReplacement("25") }
            step("Type 10, then tap PM by To: 10:00 AM is before the start, so OK is off and says why.") {
                box(R.string.fine_tune_to_hour).performTextReplacement("10")
                compose.onNodeWithText(java.text.DateFormatSymbols.getInstance().amPmStrings[1]).performClick()
            }
            step("Type 11 and tap To's AM for PM: OK saves 10:30 AM to 11:00 PM on Tuesday.") {
                box(R.string.fine_tune_to_hour).performTextReplacement("11")
                // From and To both say AM now: To's is the second.
                compose.onAllNodesWithText(java.text.DateFormatSymbols.getInstance().amPmStrings[0])[1].performClick()
                tapText(R.string.action_ok)
            }
            step("Tap Monday's cap past its hours, where only the cap is, and Fine-tune it. Its end, 12:00 AM, is midnight.") {
                touch.tap(1, 22.5f)
                tapText(R.string.week_fine_tune)
            }
            step("Type 1 in To's hour: 1:00 AM is before the start, so the cap can end the next day.") { box(R.string.fine_tune_to_hour).performTextReplacement("1") }
            step("End the next day: the cap ends at 1:00 AM on Tuesday.") { tapText(R.string.fine_tune_end_next_day) }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

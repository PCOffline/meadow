package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Many edits in a row on the week card (#239): each one keeps the days that it isn't on. */
class WeekEditsInARowStory : Story("Each edit on the week keeps the other days") {
    private val pkg = "demo.youtube"

    private fun text(id: Int) = compose.activity.getString(id)
    private fun full(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())

    /** [day]'s column in the grid. */
    private fun column(day: Int) = compose.onNode(hasContentDescription("${full(day)}.", substring = true))

    /** A long press at [from] o'clock on [day], then a drag to [to] o'clock. The whole day shows. */
    private fun draw(day: Int, from: Float, to: Float) {
        column(day).performScrollTo().performTouchInput {
            down(Offset(center.x, height * from / 24f))
            advanceEventTime(800)
            moveTo(Offset(center.x, height * (from + to) / 48f))
            moveTo(Offset(center.x, height * to / 24f))
            up()
        }
    }

    @Test
    fun story() {
        // The whole day shows at once with 30-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        try {
            show(firstCaption = "A new limit: each hour is allowed until hours are drawn.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_new), onBack = {})
                    LimitEditor(pkg, LimitEditorState(appName = "YouTube", loaded = true), onDone = {})
                }
            }
            step("Draw Sunday from 10:00 to 18:00. The other days stay allowed all day.") { draw(7, 10f, 18f) }
            step("Draw Monday from 10:00 to 18:00. Sunday keeps its hours.") { draw(1, 10f, 18f) }
            step("Drag Monday's end handle to 20:00. Sunday stays as it was.") {
                column(1).performTouchInput {
                    down(Offset(center.x, height * 18f / 24f))
                    moveTo(Offset(center.x, height * 16f / 24f))
                    moveTo(Offset(center.x, height * 20f / 24f))
                    up()
                }
            }
            step("Fine-tune Monday's hours, and add Tuesday.") {
                compose.onNodeWithText(text(R.string.week_fine_tune)).performScrollTo().performClick()
                compose.waitForIdle()
                compose.onNodeWithContentDescription(full(2)).performClick()
            }
            step("OK: Tuesday gets Monday's hours. Sunday keeps its own.") {
                compose.onNodeWithText(text(R.string.action_ok)).performClick()
            }
            step("Tap Sunday's hours.") {
                column(7).performScrollTo().performTouchInput { click(Offset(center.x, height * 14f / 24f)) }
            }
            step("Remove: Sunday is allowed all day again. Monday and Tuesday keep their hours.") {
                compose.onNodeWithText(text(R.string.week_remove)).performScrollTo().performClick()
            }
            step("Draw Wednesday from 09:00 to 17:00. Each other day stays as it was.") { draw(3, 9f, 17f) }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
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

/** A press and hold with no drag (#249): it draws nothing, and says how to draw. */
class StillPressStory : Story("Press and hold with no drag says how to draw") {
    private val pkg = "demo.youtube"

    private fun text(id: Int) = compose.activity.getString(id)
    private fun full(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())

    /** [day]'s column in the grid. */
    private fun column(day: Int) = compose.onNode(hasContentDescription("${full(day)}.", substring = true))

    @Test
    fun story() {
        // The whole day shows at once with 15-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 15)
        AppGraph.store.setWeekGuideSeen()
        try {
            show(firstCaption = "A new limit: each hour is allowed until hours are drawn.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_new), onBack = {})
                    LimitEditor(pkg, LimitEditorState(appName = "YouTube", loaded = true), onDone = {})
                }
            }
            step("Press and hold Monday at 10:00, then let go with no drag: nothing is drawn, and a note says to drag.") {
                column(1).performScrollTo().performTouchInput {
                    down(Offset(center.x, height * 10f / 24f))
                    advanceEventTime(800)
                    up()
                }
            }
            step("Press and hold again, and drag down to 18:00: Monday gets 10:00 to 18:00.") {
                column(1).performScrollTo().performTouchInput {
                    down(Offset(center.x, height * 10f / 24f))
                    advanceEventTime(800)
                    moveTo(Offset(center.x, height * 14f / 24f))
                    moveTo(Offset(center.x, height * 18f / 24f))
                    up()
                }
            }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

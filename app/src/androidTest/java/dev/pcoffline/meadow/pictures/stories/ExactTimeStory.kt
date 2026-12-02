package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.limits.WeekGridTouch
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test

/**
 * An exact time by drag (#246): the grid zooms in while a drag goes on, the edge moves by how far
 * the finger goes, a bubble says the time, and the grid zooms back when nothing is picked.
 */
class ExactTimeStory : Story("Drag to an exact time, five minutes at a time") {
    private val pkg = "demo.youtube"
    private val touch by lazy { WeekGridTouch(compose, compose.density, 5, compose::waitForIdle) }

    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun story() {
        // 5-minute steps: 6 hours show. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 5)
        AppGraph.store.setWeekGuideSeen()
        try {
            show(firstCaption = "At 5m steps, 6 hours show: from 07:00 to 13:00.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_new), onBack = {})
                    LimitEditor(pkg, LimitEditorState(appName = "YouTube", loaded = true), onDone = {})
                }
            }
            step("Press and hold Monday at 08:55, and drag down. The grid zooms in: each 5m step is a finger's height, and a bubble says 08:55–10:00.") {
                // The finger stays down, so that the picture shows the zoom and the bubble.
                val distance = touch.distance(13)
                touch.day(1).performTouchInput {
                    val y = height * 115f / 360f
                    down(Offset(center.x, y))
                    advanceEventTime(1_000)
                    moveTo(Offset(center.x, y + distance))
                }
            }
            step("Drag on to 12:00 and let go: Monday gets 08:55–12:00, and the grid stays zoomed while it is picked.") {
                val distance = touch.distance(37)
                touch.day(1).performTouchInput {
                    moveTo(Offset(center.x, height * 115f / 360f + distance))
                    up()
                }
            }
            step("Drag the start handle down one step: 09:00.") { touch.dragHandle(1, 8f + 55f / 60, 9f) }
            step("Close the hours: the grid zooms back to 07:00–13:00.") {
                compose.onNodeWithContentDescription(text(R.string.week_let_go)).performClick()
            }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

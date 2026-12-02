package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.limits.WeekGridTouch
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

    // The finger on the grid: it drags by steps, at the story's 30m step (#246).
    private val touch by lazy { WeekGridTouch(compose, compose.density, 30, compose::waitForIdle) }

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
            step("Press and hold Monday at 10:00, then let go with no drag: nothing is drawn, and a note says to drag.") {
                touch.hold(1, 10f)
            }
            step("Press and hold again, and drag down to 18:00: Monday gets 10:00 to 18:00.") {
                touch.draw(1, 10f, 18f)
            }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

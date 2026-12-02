package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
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

/** The drag step zooms the week (#248): 24 hours at 30m, 18 at 15m, 12 at 10m and 6 at 5m. */
class ZoomStepsStory : Story("Each drag step zooms the week") {
    private val pkg = "demo.youtube"

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    /** Opens the ruler's menu, now on [now], and picks [minutes]. */
    private fun pick(now: Int, minutes: Int) {
        compose.onNodeWithContentDescription(text(R.string.week_steps_now, "${now}m")).performScrollTo().performClick()
        compose.onNode(hasText("${minutes}m")).performClick()
    }

    @Test
    fun story() {
        // Opens on the whole day at 30-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        val weekdays = Schedule((1..5).associateWith { listOf(TimeWindow(600, 1320)) })
        try {
            show(firstCaption = "At 30m steps, the whole day shows.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                    LimitEditor(
                        pkg,
                        LimitEditorState(existing = AppLimit(pkg, "YouTube", dailyMinutes = 30, weeklyMinutes = 0, schedule = weekdays), appName = "YouTube", loaded = true),
                        onDone = {},
                    )
                }
            }
            step("Pick 15m on the ruler: 18 hours show, around the middle of the day.") { pick(30, 15) }
            step("Pick 10m: 12 hours show, around the same hour.") { pick(15, 10) }
            step("Pick 5m: 6 hours show, and each step is easy to see.") { pick(10, 5) }
            step("Pick 30m again: the whole day shows.") { pick(5, 30) }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.limits.WeekGridTouch
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** The limit editor takes a change that is saved while it is open, and picks and sets hours as people expect. */
class LimitEditorKeepsUpStory : Story("The limit editor keeps up with changes") {
    private val pkg = "demo.youtube"
    private var saved by mutableStateOf(
        AppLimit(pkg, "YouTube", 30, 0, schedule = Schedule(mapOf(1 to listOf(TimeWindow(600, 840)), 6 to emptyList()))),
    )

    private fun text(id: Int) = compose.activity.getString(id)
    private fun short(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, Locale.getDefault())
    private fun tapText(id: Int) = compose.onNodeWithText(text(id)).performScrollTo().performClick()
    private val touch by lazy { WeekGridTouch(compose, compose.density, 30, compose::waitForIdle) }

    @Test
    fun story() {
        // The whole day shows at once with 30-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        try {
            show(firstCaption = "YouTube's limit: 30m a day, Monday from 10:00 to 14:00, and Saturday rests.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                    LimitEditor(pkg, LimitEditorState(existing = saved, appName = "YouTube", loaded = true), onDone = {})
                }
            }
            step("A Bumblebee says yes to 45m a day while the editor is open: the daily limit says 45m.") {
                compose.runOnIdle { saved = saved.copy(dailyMinutes = 45) }
                compose.waitForIdle()
                compose.onNodeWithContentDescription("${text(R.string.limit_editor_daily)} 45m").assertExists()
            }
            step("Draw Monday from 14:00 to 18:00: the bar names the whole stretch, 10:00 to 18:00.") { touch.draw(1, 14f, 18f) }
            step("Tap Saturday, which rests all day.") {
                compose.onNodeWithContentDescription(text(R.string.week_let_go)).performClick()
                compose.onNode(hasText(short(6))).performTouchInput { click() }
            }
            step("Tap Hours: Fine-tune asks which hours.") { tapText(R.string.week_day_hours) }
            step("OK: Saturday is allowed from 10:00 to 16:00.") {
                compose.onNodeWithText(text(R.string.action_ok)).performClick()
            }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

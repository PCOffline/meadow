package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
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

/** Caps over the allowed hours (#241): the hours show under them, and a tap picks the hours first. */
class CapLookStory : Story("Caps show the hours under them") {
    private val pkg = "demo.youtube"
    private val touch by lazy { WeekGridTouch(compose, compose.density, 30, compose::waitForIdle) }

    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun story() {
        // The whole day shows at once with 30-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        // Weekdays 10:00–18:00, Saturday allowed all day, Sunday resting.
        val hours = Schedule((1..5).associateWith { listOf(TimeWindow(600, 1080)) } + mapOf(7 to emptyList()))
        val caps = listOf(
            // Across the end of the hours, on Monday to Wednesday.
            TimeCap(listOf(1, 2, 3), 960, 1260, 30),
            // Inside the hours, on Thursday.
            TimeCap(listOf(4), 720, 960, 20),
            // Past midnight, from Friday into Saturday, which allows all of it.
            TimeCap(listOf(5), 1320, 1560, 15),
            // On resting Sunday.
            TimeCap(listOf(7), 600, 840, 45),
        )
        try {
            show(firstCaption = "Each cap is a band over the hours. Over allowed hours it is solid, where the app rests anyway it is dashed and faint.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                    LimitEditor(
                        pkg,
                        LimitEditorState(existing = AppLimit(pkg, "YouTube", dailyMinutes = 30, weeklyMinutes = 0, schedule = hours, caps = caps), appName = "YouTube", loaded = true),
                        onDone = {},
                    )
                }
            }
            step("Tap Monday at 17:00, under the cap: Monday's hours are picked first.") { touch.tap(1, 17f) }
            step("Tap there again: now the cap is picked, with a thicker outline and handles on each of its days.") { touch.tap(1, 17f) }
            step("Tap there once more: nothing is picked.") { touch.tap(1, 17f) }
            step("Tap the cap at 20:00, past Monday's hours: only the cap is there, so it is picked at once.") { touch.tap(1, 20f) }
            step("Tap Sunday's cap on the resting day: it is picked at once too.") { touch.tap(7, 12f) }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

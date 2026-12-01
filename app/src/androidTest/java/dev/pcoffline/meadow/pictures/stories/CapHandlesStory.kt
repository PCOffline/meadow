package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Test
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** A cap's handles (#240): on each of its days, and each moves that end on every day. */
class CapHandlesStory : Story("Drag a cap's handles on any of its days") {
    private val pkg = "demo.youtube"

    private fun text(id: Int) = compose.activity.getString(id)
    private fun full(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())

    /** [day]'s column in the grid. */
    private fun column(day: Int) = compose.onNode(hasContentDescription("${full(day)}.", substring = true))

    /** A drag on [day]'s handle at [at] o'clock to [to]: two hours away first, past the touch slop. */
    private fun dragHandle(day: Int, at: Float, to: Float) {
        column(day).performScrollTo().performTouchInput {
            down(Offset(center.x, height * at / 24f))
            moveTo(Offset(center.x, height * (at - 2) / 24f))
            moveTo(Offset(center.x, height * to / 24f))
            up()
        }
    }

    @Test
    fun story() {
        // The whole day shows at once with 30-minute steps. Put back at the end of the story.
        AppGraph.store.setDragStep(pkg, 30)
        AppGraph.store.setWeekGuideSeen()
        val cap = TimeCap(listOf(1, 2, 3), 840, 1320, 30)
        try {
            show(firstCaption = "A cap of 30m from 14:00 to 22:00, on Monday, Tuesday and Wednesday.") {
                Column(Modifier.statusBarsPadding()) {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                    LimitEditor(
                        pkg,
                        LimitEditorState(existing = AppLimit(pkg, "YouTube", dailyMinutes = 30, weeklyMinutes = 0, caps = listOf(cap)), appName = "YouTube", loaded = true),
                        onDone = {},
                    )
                }
            }
            step("Tap the cap on Tuesday: it has handles at both ends on each of its days.") {
                column(2).performScrollTo().performTouchInput { click(Offset(center.x, height * 16f / 24f)) }
            }
            step("Drag Tuesday's end handle up to 20:00. The cap ends at 20:00 on each day.") { dragHandle(2, 22f, 20f) }
            step("Drag Wednesday's start handle down to 15:00. The cap starts at 15:00 on each day.") { dragHandle(3, 14f, 15f) }
            step("Drag Monday's end handle up past the start. The cap stops an hour long, a step past 30m, and says why.") { dragHandle(1, 20f, 14f) }
        } finally {
            AppGraph.store.setDragStep(pkg, 10)
        }
    }
}

package dev.pcoffline.meadow.limits

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A finger on the week grid, for tests and stories. An edge moves by how far the finger goes, in
 * steps of [step] (#246), so these drag by the steps from one time to another, not to a place. They
 * first scroll the grid so that the time they press shows. [waitForIdle] runs after each gesture.
 */
class WeekGridTouch(
    private val compose: SemanticsNodeInteractionsProvider,
    private val density: Density,
    private val step: Int,
    private val waitForIdle: () -> Unit,
) {
    private fun dayName(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.FULL, Locale.getDefault())
    private fun matcher(day: Int) = SemanticsMatcher("the grid's ${dayName(day)}") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith(dayName(day) + ".") } == true
    }

    /** [day]'s column in the grid, which a screen reader reads. */
    fun day(day: Int): SemanticsNodeInteraction = compose.onNode(matcher(day))

    /** How far the finger goes, in px, to move an edge [steps] steps: the least distance that `WeekPlan.fineSteps` turns into them. */
    fun distance(steps: Int): Float {
        val n = abs(steps).toDouble()
        val dp = (-1.0 / 12 + sqrt(1.0 / 144 + 4 * n / 6400)) * 3200
        return with(density) { dp.toFloat().dp.toPx() } * if (steps < 0) -1 else 1
    }

    /**
     * Scrolls the page to [day]'s column, and the grid so that [minute] shows away from its top and
     * bottom. Returns where [minute] is in the part of the column that shows, as a touch takes it.
     */
    private fun show(day: Int, minute: Int): Float {
        day(day).performScrollTo()
        waitForIdle()
        var node = day(day).fetchSemanticsNode()
        val y = node.size.height * minute / 1440f
        fun shownTop() = node.boundsInRoot.top - node.positionInRoot.y
        val shown = node.boundsInRoot.height
        if (y < shownTop() + shown / 4 || y > shownTop() + shown * 3 / 4) {
            // The grid's own scroll is the one that shows less than the whole column.
            val grid = compose.onAllNodes(hasScrollAction() and hasAnyDescendant(matcher(day))).fetchSemanticsNodes()
                .filter { it.boundsInRoot.height < node.size.height - 1 }
                .minByOrNull { it.boundsInRoot.height }
            if (grid != null) {
                val by = y - (shownTop() + shown / 2)
                compose.onNode(hasScrollAction() and SemanticsMatcher("the grid") { it.id == grid.id })
                    .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
                waitForIdle()
                node = day(day).fetchSemanticsNode()
            }
        }
        return y - shownTop()
    }

    private fun centreX(day: Int) = day(day).fetchSemanticsNode().boundsInRoot.center.x
    private fun minute(hour: Float) = (hour * 60).roundToInt()
    private fun snap(minute: Int) = ((minute + step / 2) / step * step).coerceIn(0, 1440 - step)

    /** A tap at [hour] o'clock on [day]. */
    fun tap(day: Int, hour: Float) {
        val y = show(day, minute(hour))
        day(day).performTouchInput { click(Offset(center.x, y)) }
        waitForIdle()
    }

    /**
     * A long press at [from] o'clock on [day], then a drag of the steps from there to [to] o'clock,
     * ending over [toDay], at [xShift] of the column's width from its centre. With [holdMs] 0, a plain
     * drag, as while redrawing.
     */
    fun draw(day: Int, from: Float, to: Float, toDay: Int = day, xShift: Float = 0f, holdMs: Long = 1_000) {
        val anchor = snap(minute(from))
        val steps = ((minute(to) - anchor) / step.toFloat()).roundToInt()
        val y = show(day, anchor)
        val dx = centreX(toDay) - centreX(day)
        val d = distance(steps)
        day(day).performTouchInput {
            val x = center.x + width * xShift
            down(Offset(x, y))
            if (holdMs > 0) advanceEventTime(holdMs)
            moveTo(Offset(x + dx / 2, y + d / 2))
            moveTo(Offset(x + dx, y + d))
            up()
        }
        waitForIdle()
    }

    /** A long press at [at] o'clock on [day] that ends with no drag. */
    fun hold(day: Int, at: Float) {
        val y = show(day, minute(at))
        day(day).performTouchInput {
            down(Offset(center.x, y))
            advanceEventTime(1_000)
            up()
        }
        waitForIdle()
    }

    /**
     * A drag on the handle at [at] o'clock on [day]: past the touch slop first, then the steps from
     * [at] to [to], ending over [toDay].
     */
    fun dragHandle(day: Int, at: Float, to: Float, toDay: Int = day) {
        val steps = ((minute(to) - minute(at)) / step.toFloat()).roundToInt()
        val y = show(day, minute(at))
        val dx = centreX(toDay) - centreX(day)
        val slop = with(density) { 40.dp.toPx() } * if (steps < 0) -1 else 1
        val d = distance(steps)
        day(day).performTouchInput {
            down(Offset(center.x, y))
            moveTo(Offset(center.x, y + slop))
            moveTo(Offset(center.x + dx, y + d))
            up()
        }
        waitForIdle()
    }
}

package dev.pcoffline.meadow.ui.limits

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.currentLocale
import java.time.DayOfWeek
import java.time.format.TextStyle

/** The height of a limit's week in a sheet. */
val SHEET_WEEK_HEIGHT = 168.dp

/** The height of the small week on a limit card in a chat. */
val CARD_WEEK_HEIGHT = 96.dp

/**
 * What a change does to a week: the time it allows that it didn't ([added]), the time it no longer
 * allows ([removed]), each in minutes since the day's midnight, the caps it adds ([newCaps]), and
 * the days that change in any of these ways ([changedDays]).
 */
data class WeekMarks(
    val added: Map<Int, List<IntRange>>,
    val removed: Map<Int, List<IntRange>>,
    val newCaps: List<TimeCap>,
    val changedDays: Set<Int>,
)

/** What changes from [old] to [new], day by day. A cap that is added or removed changes its days, and the next day when it goes past midnight. */
internal fun weekMarks(old: AppLimit, new: AppLimit): WeekMarks {
    val added = mutableMapOf<Int, List<IntRange>>()
    val removed = mutableMapOf<Int, List<IntRange>>()
    val changed = mutableSetOf<Int>()
    for (day in 1..7) {
        val before = allowedOn(old, day)
        val after = allowedOn(new, day)
        val more = runs(BooleanArray(DAY_MINUTES) { after[it] && !before[it] })
        val less = runs(BooleanArray(DAY_MINUTES) { before[it] && !after[it] })
        if (more.isNotEmpty()) added[day] = more
        if (less.isNotEmpty()) removed[day] = less
        if (more.isNotEmpty() || less.isNotEmpty()) changed += day
    }
    val newCaps = new.caps.filter { it !in old.caps }
    for (cap in newCaps + old.caps.filter { it !in new.caps }) {
        changed += cap.days
        if (cap.pastMidnight) changed += cap.days.map { it % 7 + 1 }
    }
    return WeekMarks(added, removed, newCaps, changed)
}

private const val DAY_MINUTES = TimeWindow.MINUTES_IN_DAY

/** Each minute of [day] that [limit] allows. */
private fun allowedOn(limit: AppLimit, day: Int): BooleanArray = when (WeekPlan.modeOf(limit.schedule, day)) {
    DayMode.ALL_DAY -> BooleanArray(DAY_MINUTES) { true }
    DayMode.RESTING -> BooleanArray(DAY_MINUTES)
    DayMode.HOURS -> BooleanArray(DAY_MINUTES).also { minutes ->
        for (s in WeekPlan.stretchesOn(limit.schedule, day)) for (m in s.from until minOf(s.to, DAY_MINUTES)) minutes[m] = true
    }
}

/** The runs of true in [minutes], as `from until to`. */
private fun runs(minutes: BooleanArray): List<IntRange> {
    val out = mutableListOf<IntRange>()
    var start = -1
    for (m in 0..minutes.size) {
        val on = m < minutes.size && minutes[m]
        if (on && start < 0) start = m
        if (!on && start >= 0) {
            out += start until m
            start = -1
        }
    }
    return out
}

/**
 * A limit's week, read only, as the week view draws it: the day names, then each day's hours from
 * 00 to 24, with its caps. Screen readers hear [description] for the whole week, or nothing when
 * it is null. With [onClick], a tap anywhere on the week calls it, and [clickLabel] says what it
 * does. With [marks], the days that change have bold names, and the week marks what changes: an
 * outline around added time and new caps (both Added), and hatching around removed time, with a
 * legend.
 */
@Composable
fun LimitWeek(
    limit: AppLimit,
    modifier: Modifier = Modifier,
    height: Dp = SHEET_WEEK_HEIGHT,
    description: String? = null,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    marks: WeekMarks? = null,
) {
    val week by AppGraph.store.weekRule.collectAsStateWithLifecycle()
    val days = weekFrom(week.first)
    val locale = currentLocale()
    val colors = weekColors()
    val removedColor = MaterialTheme.colorScheme.error
    // Named apart from the semantics action `onClick` that it calls.
    val tap = onClick
    Box(
        modifier.fillMaxWidth().clearAndSetSemantics {
            description?.let { contentDescription = it }
            if (tap != null) {
                role = Role.Button
                onClick(label = clickLabel) {
                    tap()
                    true
                }
            }
        },
    ) {
        Column {
            LeftToRight {
                Row(Modifier.fillMaxWidth().padding(start = AXIS_WIDTH, bottom = 2.dp)) {
                    days.forEach { day ->
                        val changed = marks != null && day in marks.changedDays
                        Text(
                            DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, locale),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (changed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (changed) FontWeight.ExtraBold else null,
                            textDecoration = if (changed) TextDecoration.Underline else null,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Box {
                WeekGrid(
                    schedule = limit.schedule,
                    caps = limit.caps,
                    days = days,
                    step = DEFAULT_DRAG_STEP,
                    hoursShown = 24f,
                    scroll = rememberScrollState(),
                    colors = colors,
                    picked = null,
                    redrawing = null,
                    enabled = false,
                    onZoom = {},
                    onTap = { _, _ -> },
                    onDraw = { _, _, _ -> },
                    onResize = { _, _, _ -> },
                    onStill = {},
                    onEditStart = { _, _ -> },
                    dayDescription = { "" },
                    dayActions = { emptyList() },
                    height = height,
                )
                if (marks != null) {
                    Canvas(Modifier.matchParentSize()) { drawMarks(marks, days, colors.ink, removedColor) }
                }
            }
            if (marks != null) Legend(marks, colors.ink, removedColor)
        }
        // On top of the grid, which takes each tap for itself.
        if (tap != null) Box(Modifier.matchParentSize().clickable(onClick = tap))
    }
}

/** [marks] over the grid, in the grid's own columns and hours. */
private fun DrawScope.drawMarks(marks: WeekMarks, days: List<Int>, ink: Color, removedColor: Color) {
    val axisPx = AXIS_WIDTH.toPx()
    val gapPx = DAY_GAP.toPx()
    val colWidth = (size.width - axisPx - gapPx * (days.size - 1)) / days.size
    val hourPx = size.height / 24f
    fun x(day: Int) = axisPx + days.indexOf(day) * (colWidth + gapPx)
    fun y(minute: Int) = minute / 60f * hourPx
    val radius = CornerRadius(4.dp.toPx())
    val line = 2.dp.toPx()
    for ((day, ranges) in marks.removed) {
        for (r in ranges) {
            val top = y(r.first)
            val h = y(r.last + 1) - top
            hatch(x(day), top, colWidth, h, removedColor.copy(alpha = 0.7f))
            drawRoundRect(
                removedColor, Offset(x(day) + line / 2, top + line / 2), Size(colWidth - line, h - line), radius,
                style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
        }
    }
    for ((day, ranges) in marks.added) {
        for (r in ranges) {
            val top = y(r.first)
            drawRoundRect(ink, Offset(x(day) + line / 2, top + line / 2), Size(colWidth - line, y(r.last + 1) - top - line), radius, style = Stroke(line))
        }
    }
    val inset = 3.dp.toPx()
    for (cap in marks.newCaps) {
        for (day in cap.days) {
            // A cap past midnight goes on at the top of the next day.
            val parts = listOf(day to (cap.from to minOf(cap.to, DAY_MINUTES))) +
                if (cap.pastMidnight) listOf(day % 7 + 1 to (0 to cap.to - DAY_MINUTES)) else emptyList()
            for ((d, span) in parts) {
                if (d !in days) continue
                val top = y(span.first)
                drawRoundRect(ink, Offset(x(d) + inset, top), Size(colWidth - 2 * inset, y(span.second) - top), radius, style = Stroke(line))
            }
        }
    }
}

/** Thin diagonal lines in a box. */
private fun DrawScope.hatch(left: Float, top: Float, width: Float, height: Float, color: Color) {
    val step = 5.dp.toPx()
    clipRect(left, top, left + width, top + height) {
        var x = left - height
        while (x < left + width) {
            drawLine(color, Offset(x, top + height), Offset(x + height, top), 1.dp.toPx())
            x += step
        }
    }
}

/** The legend's items, for the marks that show. New time and new caps have the same mark: Added. */
internal fun legendItems(marks: WeekMarks): List<Int> = buildList {
    if (marks.added.isNotEmpty() || marks.newCaps.isNotEmpty()) add(R.string.week_legend_added)
    if (marks.removed.isNotEmpty()) add(R.string.week_legend_removed)
}

/** What each mark means: only the marks that show. */
@Composable
private fun Legend(marks: WeekMarks, ink: Color, removedColor: Color) {
    val items = legendItems(marks)
    if (items.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(start = AXIS_WIDTH, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.padding(end = 6.dp).size(14.dp)) {
                    val line = 2.dp.toPx()
                    val radius = CornerRadius(3.dp.toPx())
                    when (item) {
                        R.string.week_legend_removed -> {
                            hatch(0f, 0f, size.width, size.height, removedColor.copy(alpha = 0.7f))
                            drawRoundRect(
                                removedColor, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), radius,
                                style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                            )
                        }
                        else -> drawRoundRect(ink, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), radius, style = Stroke(line))
                    }
                }
                Text(stringResource(item), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

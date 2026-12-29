package dev.pcoffline.meadow.ui.limits

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.minutesText
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormatSymbols
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DAY = TimeWindow.MINUTES_IN_DAY

/** The width of the hours axis, left of the days. */
internal val AXIS_WIDTH = 36.dp

/** The gap between two days. */
internal val DAY_GAP = 3.dp

/** How tall the whole day is, when the grid shows all of it. */
internal val GRID_HEIGHT = 288.dp

/** The least space between two hour labels on the axis. */
private val LABEL_SPACE = 36.dp

/** The hour height from which the grid draws a line at each quarter hour. */
private val QUARTER_LINES = 64.dp

/** How many hours apart the axis labels are, for hours [hourHeight] high: 1, 2, 3, 6 or 12. */
internal fun labelEvery(hourHeight: androidx.compose.ui.unit.Dp): Int =
    listOf(1, 2, 3, 6, 12).first { hourHeight * it >= LABEL_SPACE || it == 12 }

/** What the grid draws in, from the theme. */
@Immutable
data class WeekColors(
    val allowed: Color,
    val restingA: Color,
    val restingB: Color,
    val cap: Color,
    val onCap: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val old: Color,
    val surface: Color,
)

/**
 * The grid draws its hours and days from left to right in each language. What lines up with its
 * columns goes in here, so that a right-to-left language doesn't put a name over another day.
 */
@Composable
internal fun LeftToRight(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** A stretch or cap picked on the grid, and the handles at its ends. */
@Serializable
sealed interface Picked {
    @Serializable
    data class Hours(val stretch: Stretch) : Picked
    @Serializable
    data class Cap(val index: Int) : Picked
    @Serializable
    data class Day(val day: Int) : Picked
}

/** Something drawn now: from [anchorMinute] on [anchorDay] to [minute] on [day]. */
private data class Drawing(val anchorDay: Int, val anchorMinute: Int, val day: Int, val minute: Int)

/** What a handle moves now: what is picked from [from] to [to], at its [start] or its end. */
private data class Resizing(val from: Int, val to: Int, val start: Boolean)

/**
 * The week's hours as a grid: a column for each of [days] (in the order the week starts), hours
 * from top to bottom. Green is allowed, stripes are resting, dots are a cap.
 *
 * - A long press, then a drag, draws hours on the days it crosses. [onDraw] gets them. A press
 *   that ends with no drag draws nothing: [onStill] hears it.
 * - With [redrawing], a plain drag draws, without the long press.
 * - A tap picks a stretch, a cap, or nothing ([onTap]).
 * - The ends of what is [picked] have handles, on each of a cap's days: a drag moves that end
 *   ([onResize]). [onResize] hears `tooShort` when the finger went past a cap's shortest length.
 * - When a drag starts, [onEditStart] hears the minute under the finger and where the finger is in
 *   what shows, so that the card can zoom in around it. The edge then moves by how far the finger
 *   goes ([WeekPlan.fineSteps]), and a bubble beside it says the time.
 * - Two fingers zoom the hours ([zoom] is how many hours show at once).
 *
 * Each day is one node for screen readers, with [dayActions] and [dayDescription].
 */
@Composable
fun WeekGrid(
    schedule: Schedule?,
    caps: List<TimeCap>,
    days: List<Int>,
    step: Int,
    hoursShown: Float,
    scroll: ScrollState,
    colors: WeekColors,
    picked: Picked?,
    redrawing: Picked?,
    enabled: Boolean,
    onZoom: (Float) -> Unit,
    onTap: (day: Int, minute: Int) -> Unit,
    onDraw: (days: List<Int>, from: Int, to: Int) -> Unit,
    onResize: (from: Int, to: Int, tooShort: Boolean) -> Unit,
    onStill: () -> Unit,
    onEditStart: (minute: Int, viewY: Float) -> Unit,
    dayDescription: (Int) -> String,
    dayActions: (Int) -> List<CustomAccessibilityAction>,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = GRID_HEIGHT,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    val res = LocalResources.current
    val hourHeight = height / hoursShown
    val contentHeight = hourHeight * 24
    var drawing by remember { mutableStateOf<Drawing?>(null) }
    var resizing by remember { mutableStateOf<Resizing?>(null) }
    // The phone's clock: the bubble and the hours on the axis follow its 12- or 24-hour setting.
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    // The gestures start once; they read the latest caps and callbacks through these.
    val current by rememberUpdatedState(Triple(picked, redrawing, enabled))
    val draw by rememberLatest(onDraw)
    val resize by rememberLatest(onResize)
    val stepNow by rememberUpdatedState(step)
    val capsNow by rememberUpdatedState(caps)
    val tap by rememberLatest(onTap)
    val zoom by rememberLatest(onZoom)
    val still by rememberLatest(onStill)
    val editStart by rememberLatest(onEditStart)
    // The hours zoom while a gesture goes on: it reads their height through this.
    val hourHeightNow by rememberUpdatedState(hourHeight)

    Box(modifier.fillMaxWidth().height(minOf(height, contentHeight))) {
        Box(
            Modifier.fillMaxSize()
                // Two fingers zoom the hours; one finger is left to the other gestures.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } >= 2) {
                                val change = event.calculateZoom()
                                if (change != 1f) zoom(change)
                                event.changes.forEach(PointerInputChange::consume)
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .verticalScroll(scroll, enabled = hoursShown < 24f),
        ) {
            Box(
                Modifier.fillMaxWidth().height(contentHeight)
                    // Keyed on the days only: a zoom in the middle of a drag must not end it.
                    .pointerInput(days) {
                        val axisPx = AXIS_WIDTH.toPx()
                        val gapPx = DAY_GAP.toPx()
                        val colWidth = (size.width - axisPx - gapPx * (days.size - 1)) / days.size
                        fun hourPx(): Float = hourHeightNow.toPx()
                        fun dayAt(x: Float): Int = days[((x - axisPx) / (colWidth + gapPx)).toInt().coerceIn(0, days.size - 1)]
                        fun minuteAt(y: Float): Int = (y / hourPx() * 60).roundToInt()
                        fun yOf(minute: Int): Float = minute / 60f * hourPx()
                        fun xOf(day: Int): Float = axisPx + days.indexOf(day) * (colWidth + gapPx)
                        // Where [y] is in what shows: it stays put while the hours zoom and scroll under it.
                        fun viewY(y: Float): Float = y - scroll.value
                        // [start] moved by how far the finger went from [fromView] to [y], in steps.
                        fun moved(start: Int, fromView: Float, y: Float): Int = start + WeekPlan.fineSteps((viewY(y) - fromView).toDp().value) * stepNow
                        val edgePx = 24.dp.toPx()
                        // Near the top or bottom of what shows, the hours scroll on.
                        fun scrollNear(y: Float) {
                            val inView = viewY(y)
                            if (inView < edgePx) scope.launch { scroll.scrollBy(-hourPx() / 4) }
                            if (inView > height.toPx() - edgePx) scope.launch { scroll.scrollBy(hourPx() / 4) }
                        }

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val (pick, redraw, on) = current
                            if (!on) return@awaitEachGesture
                            val span = pick?.let { spanOf(it, capsNow) }
                            // A handle of what is picked: drag it to move that end. It takes a touch
                            // only in its own day's column, so a long press on the day next to it draws.
                            val grabbed = span?.let {
                                handlesOf(it, days).filter { h ->
                                    abs(down.position.x - (xOf(h.day) + colWidth / 2)) < colWidth / 2 && abs(down.position.y - yOf(h.minute)) < edgePx
                                }.minByOrNull { h -> abs(down.position.y - yOf(h.minute)) }
                            }
                            if (span != null && grabbed != null) {
                                val startView = viewY(down.position.y)
                                val slop = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                                editStart(minuteAt(down.position.y), startView)
                                // A cap stays longer than its amount; hours stay a step long at least.
                                val shortest = span.minutes?.let { WeekPlan.shortestCap(it, stepNow) } ?: stepNow
                                var from = span.from
                                var to = span.to
                                var tooShort = false
                                val startValue = if (grabbed.start) span.from else span.to
                                resizing = Resizing(from, to, grabbed.start)
                                drag(slop.id) { change ->
                                    change.consume()
                                    // The handle edits its own day: over another column, the finger moves the
                                    // same edge, by how far it goes. Only a cap's end past midnight is on the next day.
                                    val value = moved(startValue, startView, change.position.y)
                                    if (grabbed.start) {
                                        from = value.coerceAtMost(to - shortest).coerceAtLeast(0)
                                        tooShort = value > to - shortest
                                    } else {
                                        val last = if (grabbed.nextDay) from + DAY else DAY
                                        to = value.coerceAtLeast(from + shortest).coerceAtMost(last)
                                        tooShort = value < from + shortest
                                    }
                                    resizing = Resizing(from, to, grabbed.start)
                                    scrollNear(change.position.y)
                                }
                                resizing = null
                                resize(from, to, span.minutes != null && tooShort)
                                return@awaitEachGesture
                            }
                            // Redrawing draws at once; otherwise a long press starts a drawing.
                            val start = if (redraw != null) {
                                awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            } else {
                                awaitLongPressOrCancellation(down.id)
                            } ?: return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val anchorDay = dayAt(down.position.x)
                            val anchorMinute = WeekPlan.snap(minuteAt(down.position.y), stepNow, DAY - stepNow)
                            val startView = viewY(down.position.y)
                            editStart(anchorMinute, startView)
                            drawing = Drawing(anchorDay, anchorMinute, anchorDay, anchorMinute + stepNow)
                            var lastStep = anchorMinute
                            // A press that ends where it started draws nothing.
                            var moved = false
                            drag(start.id) { change ->
                                change.consume()
                                val minute = moved(anchorMinute, startView, change.position.y).coerceIn(0, DAY)
                                if (minute != lastStep) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    lastStep = minute
                                }
                                drawing = Drawing(anchorDay, anchorMinute, dayAt(change.position.x), minute)
                                if (minute != anchorMinute || dayAt(change.position.x) != anchorDay) moved = true
                                scrollNear(change.position.y)
                            }
                            val drawn = drawing
                            drawing = null
                            when {
                                drawn == null -> Unit
                                moved -> span(drawn, stepNow).let { (from, to) -> draw(daysBetween(days, drawn.anchorDay, drawn.day), from, to) }
                                else -> still()
                            }
                        }
                    }
                    .pointerInput(days, hoursShown) {
                        val hourPx = hourHeight.toPx()
                        val axisPx = AXIS_WIDTH.toPx()
                        val gapPx = DAY_GAP.toPx()
                        val colWidth = (size.width - axisPx - gapPx * (days.size - 1)) / days.size
                        detectTapGestures { pos ->
                            if (pos.x < axisPx) return@detectTapGestures
                            val day = days[((pos.x - axisPx) / (colWidth + gapPx)).toInt().coerceIn(0, days.size - 1)]
                            tap(day, (pos.y / hourPx * 60).toInt())
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val hourPx = hourHeight.toPx()
                    val axisPx = AXIS_WIDTH.toPx()
                    val gapPx = DAY_GAP.toPx()
                    val colWidth = (size.width - axisPx - gapPx * (days.size - 1)) / days.size
                    fun x(day: Int) = axisPx + days.indexOf(day) * (colWidth + gapPx)
                    fun y(minute: Int) = minute / 60f * hourPx
                    val radius = CornerRadius(5.dp.toPx())

                    // Hour labels, as far apart as fits: each hour, or each 2, 3 or 6 hours.
                    val every = labelEvery(hourHeight)
                    for (h in 0..24 step every) {
                        val label = axisLabel(h, whole = every == 1, is24 = is24)
                        val text = measurer.measure(label, TextStyle(fontSize = 10.sp, color = colors.muted))
                        val top = (y(h * 60) - text.size.height / 2f).coerceIn(0f, size.height - text.size.height)
                        drawText(text, topLeft = Offset(axisPx - text.size.width - 4.dp.toPx(), top))
                    }

                    for (day in days) {
                        val left = x(day)
                        val mode = WeekPlan.modeOf(schedule, day)
                        if (mode == DayMode.ALL_DAY) {
                            drawRoundRect(colors.allowed, Offset(left, 0f), Size(colWidth, size.height), radius)
                        } else {
                            stripes(left, colWidth, size.height, colors.restingA, colors.restingB, radius)
                        }
                        // A line at each label (and each quarter hour when zoomed in far).
                        val lineStep = if (hourHeight >= QUARTER_LINES) 15 else every * 60
                        var m = lineStep
                        while (m < DAY) {
                            drawLine(colors.line.copy(alpha = if (m % 60 == 0) 0.5f else 0.25f), Offset(left, y(m)), Offset(left + colWidth, y(m)), 1f)
                            m += lineStep
                        }
                    }

                    // While a handle moves, what is picked is drawn where the finger takes it.
                    val live = resizing?.let { it.from to it.to }
                    val pickedHours = (picked as? Picked.Hours)?.stretch
                    val pickedCap = (picked as? Picked.Cap)?.index

                    // Stretches: each within its day.
                    val stretches = WeekPlan.stretches(schedule)
                    for (shown in stretches) {
                        if (shown.day !in days) continue
                        val s = if (live != null && shown == pickedHours) shown.copy(from = live.first, to = live.second) else shown
                        val old = (redrawing as? Picked.Hours)?.stretch == shown
                        val fill = if (old) colors.old else colors.allowed
                        drawPart(x(s.day), y(s.from), colWidth, y(s.to) - y(s.from), fill, radius, squareTop = false, squareBottom = false)
                    }

                    // Caps: a see-through band over allowed hours, fainter where the app rests anyway, so
                    // the hours under it still show (#241). Its amount is in a chip where it starts.
                    caps.forEachIndexed { i, saved ->
                        val cap = if (live != null && i == pickedCap) saved.movedTo(live) else saved
                        val old = (redrawing as? Picked.Cap)?.index == i
                        val inset = 3.dp.toPx()
                        for (day in days) {
                            for (segment in capSegments(schedule, cap, day)) {
                                val top = y(segment.from)
                                capBand(x(day) + inset, top, colWidth - 2 * inset, y(segment.to) - top, segment, if (old) colors.old else colors.cap, colors.surface, picked = i == pickedCap)
                                if (segment.top && y(segment.to) - top > 14.dp.toPx()) {
                                    capChip(res.minutesText(cap.minutes), x(day) + colWidth / 2, top + inset, colWidth, measurer, colors)
                                }
                            }
                        }
                    }

                    // What is picked: a dark edge, with a halo in the card's colour so it shows on green. A
                    // picked cap has a thicker outline instead.
                    val edge = Stroke(2.dp.toPx())
                    when (picked) {
                        is Picked.Hours -> {
                            val s = live?.let { picked.stretch.copy(from = it.first, to = it.second) } ?: picked.stretch
                            drawRoundRect(colors.surface, Offset(x(s.day), y(s.from)), Size(colWidth, y(s.to) - y(s.from)), radius, style = Stroke(4.dp.toPx()))
                            drawRoundRect(colors.ink, Offset(x(s.day), y(s.from)), Size(colWidth, y(s.to) - y(s.from)), radius, style = edge)
                        }
                        is Picked.Cap -> Unit
                        is Picked.Day -> drawRoundRect(colors.ink, Offset(x(picked.day), 0f), Size(colWidth, size.height), radius, style = edge)
                        null -> Unit
                    }

                    // Handles at the ends of what is picked: on each day of a cap.
                    picked?.let { spanOf(it, caps) }?.let { span ->
                        val moved = live?.let { span.copy(from = it.first, to = it.second) } ?: span
                        for (h in handlesOf(moved, days)) handle(x(h.day) + colWidth / 2, y(h.minute), colors)
                    }

                    // The stretch being drawn, and its exact start and end on the axis.
                    drawing?.let { d ->
                        val (from, to) = span(d, step)
                        for (day in daysBetween(days, d.anchorDay, d.day)) {
                            drawPart(x(day), y(from), colWidth, y(to) - y(from), colors.allowed.copy(alpha = 0.6f), radius, false, false)
                            drawRoundRect(colors.ink, Offset(x(day), y(from)), Size(colWidth, y(to) - y(from)), radius, style = Stroke(2.dp.toPx()))
                        }
                        // The bubble says the hours drawn, beside the finger's edge.
                        bubble("${gridClock(from, is24)}–${gridClock(to, is24)}", y(d.minute.coerceIn(from, to)), scroll.value.toFloat(), height.toPx(), measurer, colors)
                    }
                    resizing?.let { r ->
                        // The bubble says the time of the edge that moves.
                        val edge = if (r.start) r.from else r.to
                        bubble(gridClock(if (edge > DAY) edge - DAY else edge, is24), y(if (edge > DAY) edge - DAY else edge), scroll.value.toFloat(), height.toPx(), measurer, colors)
                    }
                }
                // One node for each day, for screen readers, with the day's actions. Read out here: inside
                // LeftToRight, the functions look unchanged when the limit changes, and nothing redraws.
                val spoken = days.map { dayDescription(it) to dayActions(it) }
                LeftToRight {
                    Row(Modifier.fillMaxSize().padding(start = AXIS_WIDTH)) {
                        spoken.forEachIndexed { i, (description, actions) ->
                            if (i > 0) Spacer(Modifier.width(DAY_GAP))
                            Box(
                                Modifier.weight(1f).fillMaxSize().clearAndSetSemantics {
                                    contentDescription = description
                                    customActions = actions
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The latest [callback], for a gesture that starts once. It keeps each new instance. Two references
 * to the same local function, such as `::drawn`, are equal whatever they capture, so
 * `rememberUpdatedState` keeps the first one, with the limit of the first composition (#239).
 */
@Composable
private fun <T : Function<*>> rememberLatest(callback: T): State<T> =
    remember { mutableStateOf(callback, referentialEqualityPolicy()) }.apply { value = callback }

/**
 * What a picked stretch or cap spans: the days it starts on, [startDay] first, from [from] to [to]
 * (minutes from the start day's midnight). [minutes] is a cap's amount, null for hours.
 */
internal data class Span(val days: List<Int>, val from: Int, val to: Int, val minutes: Int?) {
    val startDay: Int get() = days.first()
}

/** A handle on the grid: in [day]'s column at [minute], at the start or the end. [nextDay]: the end of a span past midnight. */
internal data class Handle(val day: Int, val minute: Int, val start: Boolean, val nextDay: Boolean = false)

/** What [picked] spans; null for a whole day, or a cap that is gone. */
internal fun spanOf(picked: Picked, caps: List<TimeCap>): Span? = when (picked) {
    is Picked.Hours -> picked.stretch.let { Span(listOf(it.day), it.from, it.to, null) }
    is Picked.Cap -> caps.getOrNull(picked.index)?.let { Span(it.days, it.from, it.to, it.minutes) }
    is Picked.Day -> null
}

/** The handles of [span] on the days the grid shows: a start and an end on each of its days. */
internal fun handlesOf(span: Span, days: List<Int>): List<Handle> = span.days.filter { it in days }.flatMap { day ->
    listOf(
        Handle(day, span.from, start = true),
        if (span.to > DAY) Handle(nextDayIn(days, day), span.to - DAY, start = false, nextDay = true) else Handle(day, span.to, start = false),
    )
}

/** This cap with its hours from [hours]'s first to its second, as a handle moves them; as it is when they don't fit. */
private fun TimeCap.movedTo(hours: Pair<Int, Int>): TimeCap = runCatching { copy(from = hours.first, to = hours.second) }.getOrDefault(this)

/** The start and end of what is drawn: up or down from where it started, a step at least, within the day. */
private fun span(d: Drawing, step: Int): Pair<Int, Int> {
    val a = d.anchorMinute
    val b = d.minute
    val from = minOf(a, b).coerceIn(0, DAY - step)
    val to = maxOf(a, b, from + step).coerceAtMost(DAY)
    return from to to
}

/** The days from [a] to [b], in the order the grid shows them. */
private fun daysBetween(days: List<Int>, a: Int, b: Int): List<Int> {
    val i = days.indexOf(a)
    val j = days.indexOf(b)
    return days.subList(minOf(i, j), maxOf(i, j) + 1)
}

/** The day after [day], round the week. */
private fun nextDayIn(days: List<Int>, day: Int): Int = days[(days.indexOf(day) + 1) % days.size]

private fun DrawScope.drawPart(left: Float, top: Float, width: Float, height: Float, color: Color, radius: CornerRadius, squareTop: Boolean, squareBottom: Boolean) {
    if (height <= 0f) return
    drawRoundRect(color, Offset(left, top), Size(width, height), radius)
    if (squareTop) drawRect(color, Offset(left, top), Size(width, minOf(radius.y, height)))
    if (squareBottom) drawRect(color, Offset(left, top + height - minOf(radius.y, height)), Size(width, minOf(radius.y, height)))
}

/** Resting: diagonal stripes. */
private fun DrawScope.stripes(left: Float, width: Float, height: Float, a: Color, b: Color, radius: CornerRadius) {
    drawRoundRect(a, Offset(left, 0f), Size(width, height), radius)
    val gap = 8.dp.toPx()
    clipRect(left, 0f, left + width, height) {
        var x = left - height
        while (x < left + width) {
            drawLine(b, Offset(x, height), Offset(x + height, 0f), 3.dp.toPx())
            x += gap
        }
    }
}

/**
 * One [segment] of a cap: a band in [color]. Over allowed hours it has a light dotted fill, a solid
 * outline and a halo in [halo] outside it; elsewhere a fainter fill and a dashed outline. Only the
 * cap's own ends have an edge and round corners. A [picked] cap's outline is thicker.
 */
private fun DrawScope.capBand(left: Float, top: Float, width: Float, height: Float, segment: CapSegment, color: Color, halo: Color, picked: Boolean) {
    if (height <= 0f) return
    val r = minOf(6.dp.toPx(), height / 2, width / 2)
    val right = left + width
    val bottom = top + height
    fun corner(on: Boolean) = if (on) CornerRadius(r) else CornerRadius.Zero
    val shape = Path().apply {
        addRoundRect(RoundRect(Rect(left, top, right, bottom), corner(segment.top), corner(segment.top), corner(segment.bottom), corner(segment.bottom)))
    }
    drawPath(shape, color.copy(alpha = if (segment.allowed) 0.12f else 0.05f))
    clipPath(shape) { dots(left, top, width, height, color.copy(alpha = if (segment.allowed) 0.6f else 0.22f)) }
    // The outline: both sides, and the top and bottom only where the cap starts or ends.
    val outline = Path().apply {
        moveTo(left, if (segment.bottom) bottom - r else bottom)
        lineTo(left, if (segment.top) top + r else top)
        if (segment.top) {
            arcTo(Rect(left, top, left + 2 * r, top + 2 * r), 180f, 90f, false)
            lineTo(right - r, top)
            arcTo(Rect(right - 2 * r, top, right, top + 2 * r), 270f, 90f, false)
        } else {
            moveTo(right, top)
        }
        lineTo(right, if (segment.bottom) bottom - r else bottom)
        if (segment.bottom) {
            arcTo(Rect(right - 2 * r, bottom - 2 * r, right, bottom), 0f, 90f, false)
            lineTo(left + r, bottom)
            arcTo(Rect(left, bottom - 2 * r, left + 2 * r, bottom), 90f, 90f, false)
        }
    }
    val line = (if (picked) 3 else 2).dp.toPx()
    if (segment.allowed) {
        // A halo in the card's colour, so that the outline shows on allowed green.
        drawPath(outline, halo, style = Stroke(line + 2.dp.toPx()))
        drawPath(outline, color, style = Stroke(line))
    } else {
        drawPath(outline, color, style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    }
}

/** A cap's [amount] in a small chip in the cap's colour, centred on [cx], from [top]. */
private fun DrawScope.capChip(amount: String, cx: Float, top: Float, colWidth: Float, measurer: androidx.compose.ui.text.TextMeasurer, colors: WeekColors) {
    val text = measurer.measure(amount, TextStyle(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = colors.onCap))
    val pad = 4.dp.toPx()
    val w = text.size.width + 2 * pad
    if (w > colWidth) return
    drawRoundRect(colors.cap, Offset(cx - w / 2, top), Size(w, text.size.height.toFloat()), CornerRadius(6.dp.toPx()))
    drawText(text, topLeft = Offset(cx - w / 2 + pad, top))
}

/** A cap: small dots, so it reads as a cap without its colour. */
private fun DrawScope.dots(left: Float, top: Float, width: Float, height: Float, color: Color) {
    val gap = 6.dp.toPx()
    clipRect(left, top, left + width, top + height) {
        var y = top + gap / 2
        while (y < top + height) {
            var x = left + gap / 2
            while (x < left + width) {
                drawCircle(color, 1.2.dp.toPx(), Offset(x, y))
                x += gap
            }
            y += gap
        }
    }
}

private fun DrawScope.handle(cx: Float, cy: Float, colors: WeekColors) {
    val w = 22.dp.toPx()
    val h = 8.dp.toPx()
    drawRoundRect(colors.surface, Offset(cx - w / 2, cy - h / 2), Size(w, h), CornerRadius(h / 2))
    drawRoundRect(colors.ink, Offset(cx - w / 2, cy - h / 2), Size(w, h), CornerRadius(h / 2), style = Stroke(2.dp.toPx()))
}

/**
 * A dark bubble at the right of the grid with [text], at [y], and a thin line across the grid
 * there. It stays within what shows: from [viewTop], [viewHeight] tall.
 */
private fun DrawScope.bubble(text: String, y: Float, viewTop: Float, viewHeight: Float, measurer: androidx.compose.ui.text.TextMeasurer, colors: WeekColors) {
    drawLine(colors.ink, Offset(AXIS_WIDTH.toPx(), y), Offset(size.width, y), 1.5.dp.toPx())
    val laid = measurer.measure(text, TextStyle(fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = colors.surface))
    val padX = 10.dp.toPx()
    val padY = 4.dp.toPx()
    val w = laid.size.width + 2 * padX
    val h = laid.size.height + 2 * padY
    val top = (y - h / 2).coerceIn(viewTop, maxOf(viewTop, viewTop + viewHeight - h))
    val left = size.width - w - 4.dp.toPx()
    drawRoundRect(colors.ink, Offset(left, top), Size(w, h), CornerRadius(h / 2))
    drawText(laid, topLeft = Offset(left + padX, top + padY))
}

/** [minute] of the day as the grid writes it: "08:55" on a 24-hour phone, "8:55 AM" on a 12-hour one. 24:00 is midnight at the end of the day. */
internal fun gridClock(minute: Int, is24: Boolean): String {
    val h = minute / 60
    val m = minute % 60
    if (is24) return "%02d:%02d".format(h, m)
    val amPm = DateFormatSymbols.getInstance().amPmStrings
    return "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, m, amPm[if (h % 24 < 12) 0 else 1])
}

/** The axis label for [hour]: "08" or "08:00" ([whole]) on a 24-hour phone, "8 AM" on a 12-hour one. */
internal fun axisLabel(hour: Int, whole: Boolean, is24: Boolean): String {
    if (is24) return "%02d".format(hour) + if (whole) ":00" else ""
    val amPm = DateFormatSymbols.getInstance().amPmStrings
    return "%d %s".format(if (hour % 12 == 0) 12 else hour % 12, amPm[if (hour % 24 < 12) 0 else 1])
}

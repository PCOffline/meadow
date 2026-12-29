@file:OptIn(ExperimentalMaterial3Api::class)

package dev.pcoffline.meadow.ui.limits

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.clockText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DateFormatSymbols
import java.time.DayOfWeek

private const val DAY = TimeWindow.MINUTES_IN_DAY

/** How long − or + is held before it repeats, and how often it repeats then, in ms. */
private const val HOLD_MS = 450L
private const val REPEAT_MS = 90L

/**
 * What Fine-tune edits: hours from [from] to [to] on [days], or a cap of [minutes] (null for hours).
 * Only a cap's [to] can pass 1440, to end on the next day.
 */
@Serializable
data class FineTune(val days: List<Int>, val from: Int, val to: Int, val minutes: Int? = null)

/**
 * Fine-tune's rules: the times its boxes say, how − and + move them, and where hours and caps end.
 * Hours stay within their day. A cap can end the next day, but only when the person chooses it,
 * and it lasts a day at most.
 */
internal object FineTuneRules {
    /** The end from the start day's midnight, for [to] on the start day or the [nextDay]. 00:00 on the start day is midnight. */
    fun end(to: Int, nextDay: Boolean): Int = when {
        nextDay -> to + DAY
        to == 0 -> DAY
        else -> to
    }

    /**
     * What stops OK, as a string, or null. [minutes] is a cap's amount, null for hours. [real] is
     * false when a box doesn't say a real time.
     */
    fun problem(days: List<Int>, from: Int, end: Int, minutes: Int?, real: Boolean = true): Int? = when {
        !real -> R.string.fine_tune_real_time
        days.isEmpty() -> R.string.fine_tune_pick_day
        end <= from -> if (minutes != null) R.string.fine_tune_cap_end_before else R.string.schedule_bad_window
        end - from > DAY -> R.string.fine_tune_cap_day_at_most
        minutes != null && minutes >= end - from -> R.string.fine_tune_cap_longer
        else -> null
    }

    /** Whether a cap whose end is at or before its start can go on to the next day. */
    fun canEndNextDay(isCap: Boolean, from: Int, to: Int, nextDay: Boolean): Boolean = isCap && !nextDay && to != 0 && to <= from

    /** [minute] one [step] later ([later]) or earlier. The first press lands on the step: 10:07 + 10m is 10:10. Round the clock. */
    fun stepped(minute: Int, step: Int, later: Boolean): Int {
        val moved = if (later) minute / step * step + step else (minute + step - 1) / step * step - step
        return (moved % DAY + DAY) % DAY
    }

    /** The minute of the day that the [hour] and [minute] boxes say, or null when it isn't a real time. [pm] on a 12-hour phone. */
    fun parse(hour: String, minute: String, is24: Boolean, pm: Boolean): Int? {
        if (hour.length !in 1..2 || minute.length !in 1..2) return null
        val h = hour.toIntOrNull() ?: return null
        val m = minute.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return when {
            is24 -> if (h in 0..23) h * 60 + m else null
            h in 1..12 -> (h % 12 + if (pm) 12 else 0) * 60 + m
            else -> null
        }
    }

    /** What the hour box says for [minute] of the day: "08" on a 24-hour phone, "8" on a 12-hour one. */
    fun hourText(minute: Int, is24: Boolean): String {
        val h = minute / 60 % 24
        return if (is24) "%02d".format(h) else (if (h % 12 == 0) 12 else h % 12).toString()
    }

    /** What the minute box says for [minute] of the day. */
    fun minuteText(minute: Int): String = "%02d".format(minute % 60)
}

/** A time as its boxes say it: an hour, a minute, and AM or PM on a 12-hour phone. */
internal data class Boxes(val hour: String, val minute: String, val pm: Boolean) {
    constructor(minute: Int, is24: Boolean) : this(FineTuneRules.hourText(minute, is24), FineTuneRules.minuteText(minute), minute >= 720)
}

/**
 * Exact start and end times, the days they apply to, and a cap's amount (#242). The way in for a
 * screen reader, and for times a drag can't reach. From top to bottom: the days, From, To, and a
 * cap's amount. Each time has an hour and a minute box, and − and + that move it by [step].
 * [onSave] gets the result; OK is on only when there is no problem, which shows under the times.
 */
@Composable
fun FineTuneSheet(start: FineTune, firstDay: DayOfWeek, step: Int, onDismiss: () -> Unit, onSave: (FineTune) -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    var days by rememberSaveable { mutableStateOf(start.days) }
    var fromBoxes by rememberSaveable(stateSaver = BoxesSaver) { mutableStateOf(Boxes(start.from, is24)) }
    var toBoxes by rememberSaveable(stateSaver = BoxesSaver) { mutableStateOf(Boxes(start.to % DAY, is24)) }
    // The last real times the boxes said: − and + move on from these while a box is wrong.
    var lastFrom by rememberSaveable { mutableIntStateOf(start.from) }
    var lastTo by rememberSaveable { mutableIntStateOf(start.to % DAY) }
    // Only a cap ends the next day, and only by choice.
    var nextDay by rememberSaveable { mutableStateOf(start.minutes != null && start.to > DAY) }
    var minutes by rememberSaveable { mutableStateOf(start.minutes) }
    var keypad by rememberSaveable { mutableStateOf(false) }
    val cap = minutes != null
    val fromTyped = FineTuneRules.parse(fromBoxes.hour, fromBoxes.minute, is24, fromBoxes.pm)
    val toTyped = FineTuneRules.parse(toBoxes.hour, toBoxes.minute, is24, toBoxes.pm)
    val from = fromTyped ?: lastFrom
    val to = toTyped ?: lastTo
    val end = FineTuneRules.end(to, nextDay)
    val problem = FineTuneRules.problem(days, from, end, minutes, real = fromTyped != null && toTyped != null)

    fun setFrom(boxes: Boxes) {
        fromBoxes = boxes
        FineTuneRules.parse(boxes.hour, boxes.minute, is24, boxes.pm)?.let { lastFrom = it }
    }
    fun setTo(boxes: Boxes) {
        toBoxes = boxes
        FineTuneRules.parse(boxes.hour, boxes.minute, is24, boxes.pm)?.let { lastTo = it }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (cap) Icons.Outlined.Timer else Icons.Outlined.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(if (cap) R.string.limit_editor_cap_title else R.string.fine_tune_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(stringResource(R.string.fine_tune_on), style = MaterialTheme.typography.titleSmall)
            DayChips(days, firstDay, enabled = true) { days = it }

            Text(stringResource(R.string.fine_tune_from), style = MaterialTheme.typography.titleSmall)
            TimeBoxes(
                boxes = fromBoxes,
                is24 = is24,
                bad = fromTyped == null,
                names = TimeNames(R.string.fine_tune_from_hour, R.string.fine_tune_from_minute, R.string.fine_tune_from_earlier, R.string.fine_tune_from_later),
                time = clockText(from),
                onChange = ::setFrom,
                onStep = { later -> setFrom(Boxes(FineTuneRules.stepped(lastFrom, step, later), is24)) },
            )

            Text(stringResource(R.string.fine_tune_to), style = MaterialTheme.typography.titleSmall)
            TimeBoxes(
                boxes = toBoxes,
                is24 = is24,
                bad = toTyped == null,
                names = TimeNames(R.string.fine_tune_to_hour, R.string.fine_tune_to_minute, R.string.fine_tune_to_earlier, R.string.fine_tune_to_later),
                time = clockText(to),
                onChange = ::setTo,
                onStep = { later -> setTo(Boxes(FineTuneRules.stepped(lastTo, step, later), is24)) },
            )
            when {
                toTyped == null -> Unit
                nextDay -> EndNote(stringResource(R.string.fine_tune_ends_next_day, clockText(to)), stringResource(R.string.fine_tune_end_same_day)) { nextDay = false }
                to == 0 && from > 0 -> EndNote(stringResource(R.string.fine_tune_ends_midnight))
            }

            minutes?.let { m ->
                AmountField(stringResource(R.string.limit_editor_cap_minutes), Icons.Outlined.HourglassTop, m, enabled = true) { keypad = true }
            }
            problem?.let {
                Text(
                    stringResource(it),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (fromTyped != null && toTyped != null && FineTuneRules.canEndNextDay(cap, from, to, nextDay)) {
                OutlinedButton(onClick = { nextDay = true }) { Text(stringResource(R.string.fine_tune_end_next_day)) }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                Button(onClick = { onSave(FineTune(days, from, end, minutes)) }, enabled = problem == null) { Text(stringResource(R.string.action_ok)) }
            }
        }
    }
    if (keypad) {
        DurationKeypadDialog(
            title = stringResource(R.string.limit_editor_cap_minutes),
            icon = Icons.Outlined.HourglassTop,
            minutes = minutes ?: 30,
            max = DAY - 1,
            tooLong = stringResource(R.string.limit_editor_cap_too_long),
            quickPicks = listOf(15, 30, 45, 60, 90, 120),
            onDismiss = { keypad = false },
        ) {
            minutes = it
            keypad = false
        }
    }
}

/** What a screen reader calls a time's hour box, minute box, − and +. */
internal data class TimeNames(val hour: Int, val minute: Int, val earlier: Int, val later: Int)

/** [Boxes] across a configuration change. */
private val BoxesSaver = androidx.compose.runtime.saveable.listSaver<Boxes, Any>(
    save = { listOf(it.hour, it.minute, it.pm) },
    restore = { Boxes(it[0] as String, it[1] as String, it[2] as Boolean) },
)

/**
 * A time as − , an hour box, a minute box, AM or PM on a 12-hour phone, and + . The boxes take
 * numbers; a [bad] time outlines them in red. − and + say the new [time] to a screen reader. The
 * boxes narrow where the row is short of room. Without [amPm], its place is elsewhere.
 */
@Composable
internal fun TimeBoxes(
    boxes: Boxes,
    is24: Boolean,
    bad: Boolean,
    names: TimeNames,
    time: String,
    onChange: (Boxes) -> Unit,
    amPm: Boolean = !is24,
    onStep: (later: Boolean) -> Unit,
) {
    fun digits(text: String) = text.filter(Char::isDigit).take(2)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StepButton("−", stringResource(names.earlier), time) { onStep(false) }
        NumberBox(boxes.hour, stringResource(names.hour), bad, Modifier.weight(1f, fill = false)) { onChange(boxes.copy(hour = digits(it))) }
        Text(":", style = MaterialTheme.typography.headlineSmall)
        NumberBox(boxes.minute, stringResource(names.minute), bad, Modifier.weight(1f, fill = false)) { onChange(boxes.copy(minute = digits(it))) }
        if (amPm) AmPmButton(boxes, onChange)
        StepButton("+", stringResource(names.later), time) { onStep(true) }
    }
}

/** AM or PM on a 12-hour phone: a tap changes it. */
@Composable
internal fun AmPmButton(boxes: Boxes, onChange: (Boxes) -> Unit) {
    val names = DateFormatSymbols.getInstance().amPmStrings
    TextButton(onClick = { onChange(boxes.copy(pm = !boxes.pm)) }, modifier = Modifier.width(64.dp)) {
        Text(names[if (boxes.pm) 1 else 0], style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * A box for an hour or a minute: two digits, from the number keyboard. It is an outlined text field
 * with less room at its sides, so that both digits fit where a narrow phone narrows the box.
 */
@Composable
private fun NumberBox(value: String, name: String, bad: Boolean, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val notATime = stringResource(R.string.fine_tune_real_time)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.headlineSmall.copy(color = colors.onSurface, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(if (bad) colors.error else colors.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        interactionSource = interactions,
        modifier = modifier.width(68.dp).defaultMinSize(minHeight = OutlinedTextFieldDefaults.MinHeight).semantics {
            contentDescription = name
            if (bad) error(notATime)
        },
        decorationBox = { digits ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = value,
                innerTextField = digits,
                enabled = true,
                singleLine = true,
                visualTransformation = VisualTransformation.None,
                interactionSource = interactions,
                isError = bad,
                contentPadding = OutlinedTextFieldDefaults.contentPadding(start = 4.dp, end = 4.dp),
            )
        },
    )
}

/**
 * − or +: a tap moves the time a step; held, it repeats, first after [HOLD_MS], then every
 * [REPEAT_MS]. A screen reader hears [description] and the new [time].
 */
@Composable
private fun StepButton(symbol: String, description: String, time: String, onStep: () -> Unit) {
    val scope = rememberCoroutineScope()
    val step by rememberUpdatedState(onStep)
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(48.dp).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .semantics {
                role = Role.Button
                contentDescription = description
                stateDescription = time
                onClick {
                    step()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    step()
                    val repeat = scope.launch {
                        delay(HOLD_MS)
                        while (true) {
                            step()
                            delay(REPEAT_MS)
                        }
                    }
                    waitForUpOrCancellation()
                    repeat.cancel()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/** Where the end falls, under the end time, and a button that changes it. */
@Composable
private fun EndNote(note: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Outlined.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f, fill = false))
        action?.let { TextButton(onClick = onAction) { Text(it) } }
    }
}

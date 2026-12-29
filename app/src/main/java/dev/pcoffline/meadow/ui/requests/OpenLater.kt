@file:OptIn(ExperimentalLayoutApi::class)

package dev.pcoffline.meadow.ui.requests

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.limits.AmPmButton
import dev.pcoffline.meadow.ui.limits.AmountRow
import dev.pcoffline.meadow.ui.limits.Boxes
import dev.pcoffline.meadow.ui.limits.BreaksCard
import dev.pcoffline.meadow.ui.limits.DurationKeypadDialog
import dev.pcoffline.meadow.ui.limits.FineTuneRules
import dev.pcoffline.meadow.ui.limits.SwitchRow
import dev.pcoffline.meadow.ui.limits.TimeBoxes
import dev.pcoffline.meadow.ui.limits.TimeNames
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.shortDay
import java.time.LocalDate
import java.time.ZonedDateTime

/** How far − and + move a time. */
private const val STEP = 15

/** What stops an ask for a time to come. */
internal enum class LaterProblem { NOT_A_TIME, EMPTY, PASSED, OPEN_THEN, TOTAL_TOO_LONG }

/**
 * A time to come as its form holds it: the day, what the boxes say, and its own rules. [lastFrom]
 * and [lastTo] are the last real times: − and + move on from these while a box is wrong.
 */
internal data class LaterDraft(
    val day: LocalDate,
    val from: Boxes,
    val to: Boxes,
    val lastFrom: Int,
    val lastTo: Int,
    val totalMinutes: Int? = null,
    val breaks: Breaks? = null,
) {
    private fun Boxes.time(is24: Boolean): Int? = FineTuneRules.parse(hour, minute, is24, pm)

    fun fromTime(is24: Boolean): Int? = from.time(is24)

    fun toTime(is24: Boolean): Int? = to.time(is24)

    fun withFrom(boxes: Boxes, is24: Boolean) = copy(from = boxes, lastFrom = boxes.time(is24) ?: lastFrom)

    fun withTo(boxes: Boxes, is24: Boolean) = copy(to = boxes, lastTo = boxes.time(is24) ?: lastTo)

    /** The time to come that it says, or null while its boxes don't. An end before the start is on the next day. */
    fun open(is24: Boolean): OpenTime? {
        val start = fromTime(is24) ?: return null
        val length = Math.floorMod((toTime(is24) ?: return null) - start, TimeWindow.MINUTES_IN_DAY)
        return OpenTime(Days.key(day), start, length, totalMinutes, breaks).takeIf { length > 0 }
    }

    /** What stops the ask at [now], with the times in [approved] already open, or null. */
    fun problem(is24: Boolean, now: ZonedDateTime, approved: List<OpenTime>): LaterProblem? {
        if (fromTime(is24) == null || toTime(is24) == null) return LaterProblem.NOT_A_TIME
        val open = open(is24) ?: return LaterProblem.EMPTY
        return when {
            open.startMillis(now.zone) <= now.toInstant().toEpochMilli() -> LaterProblem.PASSED
            approved.any(open::overlaps) -> LaterProblem.OPEN_THEN
            totalMinutes != null && totalMinutes >= open.minutes -> LaterProblem.TOTAL_TOO_LONG
            else -> null
        }
    }

    companion object {
        /** An hour from the next full hour, or [like] again: today, or tomorrow when that has started. */
        fun starting(now: ZonedDateTime, is24: Boolean, like: OpenTime? = null): LaterDraft {
            val next = now.plusHours(1)
            val from = like?.from ?: (next.hour * 60)
            val to = like?.to ?: ((from + 60) % TimeWindow.MINUTES_IN_DAY)
            val today = now.toLocalDate()
            val day = if (from > now.hour * 60 + now.minute) today else today.plusDays(1)
            return LaterDraft(day, Boxes(from, is24), Boxes(to, is24), from, to, like?.totalMinutes, like?.breaks)
        }

        /** Across a configuration change. No amount is 0, so 0 is none. */
        val Saver = listSaver<LaterDraft, Any>(
            save = {
                listOf(
                    Days.key(it.day), it.from.hour, it.from.minute, it.from.pm, it.to.hour, it.to.minute, it.to.pm,
                    it.lastFrom, it.lastTo, it.totalMinutes ?: 0, it.breaks?.afterMinutes ?: 0, it.breaks?.restMinutes ?: 0,
                )
            },
            restore = {
                LaterDraft(
                    LocalDate.parse(it[0] as String), Boxes(it[1] as String, it[2] as String, it[3] as Boolean), Boxes(it[4] as String, it[5] as String, it[6] as Boolean),
                    it[7] as Int, it[8] as Int, (it[9] as Int).takeIf { total -> total > 0 }, (it[10] as Int).takeIf { after -> after > 0 }?.let { after -> Breaks(after, it[11] as Int) },
                )
            },
        )
    }
}

/**
 * The ask's form for a time to come: the day, From and To, and the time's own rules. With none, the
 * app is fully open in it. [approved] are the times that [appName] already opens. A tap on a day or
 * a switch closes the keyboard, which would hide what the tap shows.
 */
@Composable
internal fun OpenLaterForm(draft: LaterDraft, appName: String, approved: List<OpenTime>, onChange: (LaterDraft) -> Unit) {
    val now = LocalNow.current()
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    val open = draft.open(is24)
    val focus = LocalFocusManager.current
    val pick = { next: LaterDraft ->
        focus.clearFocus()
        onChange(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DayPicker(draft.day, now.toLocalDate()) { pick(draft.copy(day = it)) }
        TimeRow(
            stringResource(R.string.fine_tune_from), draft.from, draft.lastFrom, is24, draft.fromTime(is24) == null,
            TimeNames(R.string.fine_tune_from_hour, R.string.fine_tune_from_minute, R.string.fine_tune_from_earlier, R.string.fine_tune_from_later),
        ) { onChange(draft.withFrom(it, is24)) }
        TimeRow(
            stringResource(R.string.fine_tune_to), draft.to, draft.lastTo, is24, draft.toTime(is24) == null,
            TimeNames(R.string.fine_tune_to_hour, R.string.fine_tune_to_minute, R.string.fine_tune_to_earlier, R.string.fine_tune_to_later),
        ) { onChange(draft.withTo(it, is24)) }
        if (open != null) {
            Text(
                lengthText(open),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        draft.problem(is24, now, approved)?.let { problem ->
            Text(
                problemText(problem, draft, open, appName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (problem == LaterProblem.PASSED) {
                TextButton(onClick = { pick(draft.copy(day = now.toLocalDate().plusDays(1))) }) { Text(stringResource(R.string.ask_to_tomorrow)) }
            }
        }
        OwnRules(draft, open?.minutes, pick)
    }
}

@Composable
private fun DayPicker(day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    Text(stringResource(R.string.ask_day), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ahead in 0L until OpenTime.DAYS_AHEAD) {
            val date = today.plusDays(ahead)
            val name = when (ahead) {
                0L -> stringResource(R.string.ask_day_today)
                1L -> stringResource(R.string.ask_day_tomorrow)
                else -> shortDay(date.dayOfWeek.value)
            }
            FilterChip(selected = date == day, onClick = { onPick(date) }, label = { Text(name) })
        }
    }
}

/** From or To: its name, with AM or PM next to it on a 12-hour phone, and its boxes under them. */
@Composable
private fun TimeRow(label: String, boxes: Boxes, last: Int, is24: Boolean, bad: Boolean, names: TimeNames, onChange: (Boxes) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (!is24) AmPmButton(boxes, onChange)
    }
    TimeBoxes(boxes, is24, bad, names, clockText(last), onChange, amPm = false) { later ->
        onChange(Boxes(FineTuneRules.stepped(last, STEP, later), is24))
    }
}

/** "Open for 3h. Ends the next day, at 01:00." */
@Composable
private fun lengthText(open: OpenTime): String {
    val length = stringResource(R.string.ask_open_length, minutesText(open.minutes))
    val end = when {
        open.to == 0 -> stringResource(R.string.fine_tune_ends_midnight)
        open.to < open.from -> stringResource(R.string.fine_tune_ends_next_day, clockText(open.to))
        else -> return length
    }
    return "$length $end"
}

@Composable
private fun problemText(problem: LaterProblem, draft: LaterDraft, open: OpenTime?, appName: String): String = when (problem) {
    LaterProblem.NOT_A_TIME -> stringResource(R.string.fine_tune_real_time)
    LaterProblem.EMPTY -> stringResource(R.string.schedule_bad_window)
    LaterProblem.PASSED -> stringResource(R.string.ask_passed, clockText(draft.lastFrom))
    LaterProblem.OPEN_THEN -> stringResource(R.string.ask_already_open, appName)
    LaterProblem.TOTAL_TOO_LONG -> stringResource(R.string.ask_total_too_long, minutesText(open?.minutes ?: 0))
}

/** What holds the app back in the time asked for: a total of its own, and breaks of its own. Both start off. */
@Composable
private fun OwnRules(draft: LaterDraft, length: Int?, onChange: (LaterDraft) -> Unit) {
    var keypad by rememberSaveable { mutableStateOf(false) }
    val total = draft.totalMinutes
    Column {
        SwitchRow(stringResource(R.string.ask_total), Icons.Outlined.Timer, total != null, enabled = true) { on ->
            onChange(draft.copy(totalMinutes = if (on) ((length ?: DEFAULT_LENGTH) / 2).coerceIn(1, 60) else null))
        }
        if (total != null) AmountRow(stringResource(R.string.ask_total_at_most), Icons.Outlined.HourglassTop, total, enabled = true) { keypad = true }
    }
    BreaksCard(draft.breaks, enabled = true, start = Breaks(Breaks.DEFAULT_AFTER, SHORT_REST)) { onChange(draft.copy(breaks = it)) }
    if (keypad && total != null) {
        val longest = length ?: TimeWindow.MINUTES_IN_DAY
        DurationKeypadDialog(
            title = stringResource(R.string.ask_total_at_most),
            icon = Icons.Outlined.HourglassTop,
            minutes = total,
            max = longest - 1,
            tooLong = stringResource(R.string.ask_total_max, minutesText(longest)),
            quickPicks = listOf(15, 30, 60, 90, 120).filter { it < longest },
            onDismiss = { keypad = false },
        ) {
            onChange(draft.copy(totalMinutes = it))
            keypad = false
        }
    }
}

/** The length to halve for a total while the boxes say no time. */
private const val DEFAULT_LENGTH = 120

/** The rest that breaks in a time to come start with, in minutes. A limit's start with an hour. */
private const val SHORT_REST = 15

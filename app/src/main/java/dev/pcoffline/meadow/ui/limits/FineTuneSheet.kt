@file:OptIn(ExperimentalMaterial3Api::class)

package dev.pcoffline.meadow.ui.limits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.currentLocale
import java.time.DayOfWeek
import java.time.format.TextStyle

private const val DAY = TimeWindow.MINUTES_IN_DAY

/** The times the lists offer, in minutes since midnight. */
private const val LIST_STEP = 5

/**
 * What Fine-tune edits: hours from [from] to [to] on [days], or a cap of [minutes] (null for hours).
 * Only a cap's [to] can pass 1440, to end on the next day.
 */
data class FineTune(val days: List<Int>, val from: Int, val to: Int, val minutes: Int? = null)

/**
 * Fine-tune's rules for the end of hours or a cap. Hours stay within their day. A cap can end the
 * next day, but only when the person chooses it, and it lasts a day at most.
 */
internal object FineTuneRules {
    /** The end from the start day's midnight, for [to] on the start day or the [nextDay]. 00:00 on the start day is midnight. */
    fun end(to: Int, nextDay: Boolean): Int = when {
        nextDay -> to + DAY
        to == 0 -> DAY
        else -> to
    }

    /** What stops OK, as a string, or null. [minutes] is a cap's amount, null for hours. */
    fun problem(days: List<Int>, from: Int, end: Int, minutes: Int?): Int? = when {
        days.isEmpty() -> R.string.fine_tune_pick_day
        end <= from -> if (minutes != null) R.string.fine_tune_cap_end_before else R.string.schedule_bad_window
        end - from > DAY -> R.string.fine_tune_cap_day_at_most
        minutes != null && minutes >= end - from -> R.string.limit_editor_cap_too_long
        else -> null
    }

    /** Whether a cap whose end is at or before its start can go on to the next day. */
    fun canEndNextDay(isCap: Boolean, from: Int, to: Int, nextDay: Boolean): Boolean = isCap && !nextDay && to != 0 && to <= from
}

/**
 * Exact start and end times from a list, the days they apply to, and a cap's amount. The way in
 * for a screen reader, and for times a drag can't reach. [onSave] gets the result; it saves only
 * when the hours end after they start, last a day at most, and are longer than a cap's amount.
 */
@Composable
fun FineTuneSheet(start: FineTune, firstDay: DayOfWeek, onDismiss: () -> Unit, onSave: (FineTune) -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var days by rememberSaveable { mutableStateOf(start.days) }
    var startDay by rememberSaveable { mutableIntStateOf(start.days.firstOrNull() ?: firstDay.value) }
    var from by rememberSaveable { mutableIntStateOf(start.from) }
    // Only a cap ends the next day, and only by choice.
    var nextDay by rememberSaveable { mutableStateOf(start.minutes != null && start.to > DAY) }
    var to by rememberSaveable { mutableIntStateOf(start.to % DAY) }
    var minutes by rememberSaveable { mutableStateOf(start.minutes) }
    var keypad by rememberSaveable { mutableStateOf(false) }
    val cap = minutes != null
    val end = FineTuneRules.end(to, nextDay)
    val problem = FineTuneRules.problem(days, from, end, minutes)
    val locale = currentLocale()
    fun name(day: Int) = DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, locale)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (cap) Icons.Outlined.Timer else Icons.Outlined.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(if (cap) R.string.limit_editor_cap_title else R.string.fine_tune_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker(stringResource(R.string.fine_tune_starts), name(startDay), weekFrom(firstDay).map { it to name(it) }, Modifier.weight(1f)) {
                    days = (days - startDay + it).distinct().sorted()
                    startDay = it
                }
                Picker(stringResource(R.string.fine_tune_at), clockText(from), times(), Modifier.weight(1.2f)) { from = it }
            }
            Picker(stringResource(R.string.fine_tune_ends), clockText(to), times(), Modifier.fillMaxWidth()) { to = it }
            when {
                nextDay -> EndNote(stringResource(R.string.fine_tune_ends_next_day, clockText(to)), stringResource(R.string.fine_tune_end_same_day)) { nextDay = false }
                to == 0 && from > 0 -> EndNote(stringResource(R.string.fine_tune_ends_midnight))
            }
            Text(stringResource(if (cap) R.string.fine_tune_cap_days else R.string.fine_tune_days), style = MaterialTheme.typography.titleSmall)
            DayChips(days, firstDay, enabled = true) { days = it }
            minutes?.let { m ->
                AmountField(stringResource(R.string.limit_editor_cap_minutes), Icons.Outlined.HourglassTop, m, enabled = true) { keypad = true }
            }
            problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (FineTuneRules.canEndNextDay(cap, from, to, nextDay)) {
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

/** Where the end falls, under the end time, and a button that changes it. */
@Composable
private fun EndNote(note: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Outlined.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f, fill = false))
        action?.let { TextButton(onClick = onAction) { Text(it) } }
    }
}

/** Each time of the day in steps of [LIST_STEP], as the phone writes it. */
@Composable
private fun times(): List<Pair<Int, String>> = (0 until DAY step LIST_STEP).map { it to clockText(it) }

/** A field that opens a list to pick from. The list opens at the choice now. */
@Composable
private fun Picker(label: String, value: String, options: List<Pair<Int, String>>, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        val chosen = options.indexOfFirst { it.second == value }.coerceAtLeast(0)
        // Each item is 48dp tall: open with the choice now in the middle.
        val scroll = rememberScrollState(initial = with(androidx.compose.ui.platform.LocalDensity.current) { ((chosen - 3).coerceAtLeast(0) * 48).dp.roundToPx() })
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, scrollState = scroll) {
            options.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text, style = if (text == value) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge) },
                    onClick = {
                        onPick(key)
                        open = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

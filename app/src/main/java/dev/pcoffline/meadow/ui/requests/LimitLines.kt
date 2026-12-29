package dev.pcoffline.meadow.ui.requests

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.data.dailyMinutesOn
import dev.pcoffline.meadow.ui.capHoursText
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.daysText
import dev.pcoffline.meadow.ui.limits.DayMode
import dev.pcoffline.meadow.ui.limits.LimitWeek
import dev.pcoffline.meadow.ui.limits.Stretch
import dev.pcoffline.meadow.ui.limits.WeekPlan
import dev.pcoffline.meadow.ui.limits.weekMarks
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.shortDay
import dev.pcoffline.meadow.ui.windowsText

/** What a change does to one part of a limit. */
enum class LineChange { SAME, CHANGED, ADDED, REMOVED }

/** Which part of a limit a row is about; it sets the row's icon. */
enum class LinePart { DAILY, DAILY_ON, WEEKLY, HOURS, CAP, BREAKS }

/** How a piece of a changed row reads: as it stays, as it was (struck), or as it will be (bold). */
enum class TokenKind { SAME, OLD, NEW }

/** A piece of a changed row's value. */
data class Token(val text: String, val kind: TokenKind)

/**
 * One row of a limit: its part ([label]) and its [value]. A changed part also has the value it
 * [was], and [tokens]: its value piece by piece, where only what changes is struck or bold. A
 * removed cap's [value] is the cap that goes. [description] is what a screen reader says.
 */
data class LimitLine(
    val label: String,
    val value: String,
    val was: String?,
    val change: LineChange,
    val description: String,
    val part: LinePart = LinePart.HOURS,
    val tokens: List<Token> = emptyList(),
)

/**
 * The rows of [new], each with what changes from [old]. Without [old], the rows of [new] alone.
 * Each part shows: the daily limit, days with their own, the weekly limit, the allowed hours and
 * each cap. Hours that differ by day show one row for each set of days with the same change.
 */
fun Resources.limitLines(new: AppLimit, old: AppLimit?): List<LimitLine> {
    val was = old ?: new
    val diff = old != null
    val lines = mutableListOf<LimitLine>()

    fun line(label: String, before: String, after: String, part: LinePart, tokens: List<Token>? = null) {
        lines += if (before == after) {
            val description = if (diff) R.string.limit_line_same_description else R.string.limit_line_description
            LimitLine(label, after, null, LineChange.SAME, getString(description, label, after), part)
        } else {
            LimitLine(
                label, after, before, LineChange.CHANGED, getString(R.string.limit_line_changed_description, label, before, after), part,
                tokens ?: listOf(Token(before, TokenKind.OLD), Token(after, TokenKind.NEW)),
            )
        }
    }
    fun minutes(m: Int) = if (m > 0) minutesText(m) else getString(R.string.limit_no_limit).capitalized()

    if (new.dailyMinutes > 0 || was.dailyMinutes > 0) {
        line(getString(R.string.limit_line_daily), minutes(was.dailyMinutes), minutes(new.dailyMinutes), LinePart.DAILY)
    }
    val ownDays = (1..7).filter { it in new.dayMinutes || it in was.dayMinutes }
    for ((days, pair) in groupDays(ownDays) { was.dailyMinutesOn(it) to new.dailyMinutesOn(it) }) {
        line(getString(R.string.limit_line_daily_on, dayNames(days)), minutes(pair.first), minutes(pair.second), LinePart.DAILY_ON)
    }
    if (new.weeklyMinutes > 0 || was.weeklyMinutes > 0) {
        line(getString(R.string.limit_line_weekly), minutes(was.weeklyMinutes), minutes(new.weeklyMinutes), LinePart.WEEKLY)
    }
    if (new.schedule != null || was.schedule != null) {
        // Days with the same hours share a row: the key leaves out which day a stretch is on.
        fun key(day: DayHours) = day.first to day.second.map { it.from to it.to }
        val groups = groupDays((1..7).toList()) { key(hoursOn(was, it)) to key(hoursOn(new, it)) }
        for ((days, _) in groups) {
            val label = if (groups.size == 1) getString(R.string.limit_line_hours) else getString(R.string.limit_line_hours_on, dayNames(days))
            val day = days.first()
            val before = hoursOn(was, day)
            val after = hoursOn(new, day)
            line(label, hoursText(before).capitalized(), hoursText(after).capitalized(), LinePart.HOURS, hoursTokens(before, after))
        }
    }
    val cap = getString(R.string.limit_line_cap)
    fun capText(c: TimeCap) =
        getString(R.string.limit_cap, minutesText(c.minutes), capHoursText(c), daysText(c.days))
    for (c in new.caps) {
        val text = capText(c)
        lines += if (!diff || c in was.caps) {
            val description = if (diff) R.string.limit_line_same_description else R.string.limit_line_description
            LimitLine(cap, text, null, LineChange.SAME, getString(description, cap, text), LinePart.CAP)
        } else {
            LimitLine(cap, text, null, LineChange.ADDED, getString(R.string.limit_line_new_description, text), LinePart.CAP)
        }
    }
    if (diff) {
        for (c in was.caps.filter { it !in new.caps }) {
            val text = capText(c)
            lines += LimitLine(cap, text, null, LineChange.REMOVED, getString(R.string.limit_line_removed_description, text), LinePart.CAP)
        }
    }
    if (new.breaks != null || was.breaks != null) {
        fun breaksText(b: Breaks?) = b?.let { getString(R.string.limit_line_breaks_value, minutesText(it.afterMinutes), minutesText(it.restMinutes)) }
            ?: getString(R.string.week_off)
        line(getString(R.string.limit_line_breaks), breaksText(was.breaks), breaksText(new.breaks), LinePart.BREAKS)
    }
    return lines
}

/** A day's hours as the week view shows them: its mode, and its stretches (one past midnight on the day it starts). */
internal typealias DayHours = Pair<DayMode, List<Stretch>>

private fun hoursOn(limit: AppLimit, day: Int): DayHours {
    val stretches = WeekPlan.stretchesOn(limit.schedule, day)
    val mode = WeekPlan.modeOf(limit.schedule, day)
    // A day whose only hours go on from the day before has none of its own.
    return (if (mode == DayMode.HOURS && stretches.isEmpty()) DayMode.RESTING else mode) to stretches
}

/**
 * A day's new hours, piece by piece, with only the times that change struck (the old time) and
 * bold (the new one): "~~09:00~~ 08:00–10:00, 11:00–12:00". Each new stretch is matched with the
 * first old one that it overlaps. A new stretch with no match is "+08:00–10:00"; an old one with
 * no match is struck at the end. All day and not allowed change as one word.
 */
internal fun Resources.hoursTokens(old: DayHours, new: DayHours): List<Token> {
    if (old.first != DayMode.HOURS || new.first != DayMode.HOURS) {
        return listOf(Token(hoursText(old).capitalized(), TokenKind.OLD), Token(hoursText(new).capitalized(), TokenKind.NEW))
    }
    val dash = getString(R.string.schedule_window, "", "")
    fun clock(minute: Int) = clockText(minute % TimeWindow.MINUTES_IN_DAY)
    val olds = old.second
    val used = mutableSetOf<Int>()
    val out = mutableListOf<Token>()
    new.second.forEachIndexed { i, s ->
        if (i > 0) out += Token(", ", TokenKind.SAME)
        val match = olds.indices.firstOrNull { it !in used && olds[it].from < s.to && s.from < olds[it].to }
        if (match == null) {
            out += Token("+" + clock(s.from) + dash + clock(s.to), TokenKind.NEW)
            return@forEachIndexed
        }
        used += match
        val o = olds[match]
        if (o.from != s.from) out += Token(clock(o.from), TokenKind.OLD)
        out += Token(clock(s.from), if (o.from != s.from) TokenKind.NEW else TokenKind.SAME)
        out += Token(dash, TokenKind.SAME)
        if (o.to != s.to) out += Token(clock(o.to), TokenKind.OLD)
        out += Token(clock(s.to), if (o.to != s.to) TokenKind.NEW else TokenKind.SAME)
    }
    for (k in olds.indices.filter { it !in used }) {
        out += Token(", ", TokenKind.SAME)
        out += Token(clock(olds[k].from) + dash + clock(olds[k].to), TokenKind.OLD)
    }
    return out
}

/** A day's hours in words: "10:00–02:00", "all day" or "not allowed". */
private fun Resources.hoursText(day: DayHours): String = when (day.first) {
    DayMode.ALL_DAY -> windowsText(listOf(TimeWindow.ALL_DAY))
    DayMode.RESTING -> windowsText(emptyList())
    DayMode.HOURS -> day.second.joinToString(", ") { getString(R.string.schedule_window, clockText(it.from), clockText(it.to % TimeWindow.MINUTES_IN_DAY)) }
}

/** [days] in order, grouped by [key], each group in the order of its first day. */
private fun <K> groupDays(days: List<Int>, key: (Int) -> K): List<Pair<List<Int>, K>> =
    days.groupBy(key).map { (k, ds) -> ds to k }

/** [days] by name, with three or more days in a row as one span: "Mon–Fri", "Sat, Sun". */
private fun Resources.dayNames(days: List<Int>): String {
    val runs = mutableListOf<MutableList<Int>>()
    for (day in days.sorted()) if (runs.lastOrNull()?.last() == day - 1) runs.last() += day else runs += mutableListOf(day)
    return runs.flatMap { run ->
        if (run.size >= 3) listOf(getString(R.string.schedule_window, shortDay(run.first()), shortDay(run.last()))) else run.map { shortDay(it) }
    }.joinToString(", ")
}

private fun String.capitalized() = replaceFirstChar { it.uppercase() }

/**
 * The rows of a limit, as [limitLines] makes them, each with the icon of its part. A part that
 * changes has a tint (none when not [tinted]), and only what changes in it is struck or bold. A
 * new or removed cap says so in words, not only in colour. With [foldSame], the parts that stay
 * fold into one line, "Stays the same: …", that a tap opens.
 */
@Composable
fun LimitLines(lines: List<LimitLine>, modifier: Modifier = Modifier, tinted: Boolean = true, foldSame: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(false) }
    val same = lines.filter { it.change == LineChange.SAME }
    val fold = foldSame && same.isNotEmpty() && same.size < lines.size
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.filter { !fold || it.change != LineChange.SAME }.forEach { LimitLineRow(it, tinted) }
        if (fold) {
            StaysTheSame(same.map { it.label }, open) { open = !open }
            if (open) same.forEach { LimitLineRow(it, tinted) }
        }
    }
}

/** One line that names the parts that stay, and opens or closes their rows. */
@Composable
private fun StaysTheSame(labels: List<String>, open: Boolean, onToggle: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = stringResource(if (open) R.string.limit_line_stays_hide else R.string.limit_line_stays_show), role = Role.Button, onClick = onToggle)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = muted,
            modifier = Modifier.padding(end = 8.dp).size(20.dp),
        )
        Text(stringResource(R.string.limit_line_stays, labels.joinToString(" · ")), style = MaterialTheme.typography.bodyMedium, color = muted)
    }
}

@Composable
private fun LimitLineRow(line: LimitLine, tinted: Boolean) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        !tinted || line.change == LineChange.SAME -> Color.Transparent
        line.change == LineChange.REMOVED -> colors.errorContainer
        else -> colors.primaryContainer
    }
    val onTint = when {
        line.change == LineChange.SAME -> colors.onSurfaceVariant
        !tinted -> colors.onSurface
        line.change == LineChange.REMOVED -> colors.onErrorContainer
        else -> colors.onPrimaryContainer
    }
    val iconTint = when {
        line.change == LineChange.SAME -> colors.onSurfaceVariant
        line.change == LineChange.REMOVED -> colors.error
        else -> colors.primary
    }
    val body = MaterialTheme.typography.bodyMedium
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(tint)
            .clearAndSetSemantics { contentDescription = line.description }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            when (line.part) {
                LinePart.DAILY -> Icons.Outlined.Today
                LinePart.DAILY_ON -> Icons.Outlined.CalendarToday
                LinePart.WEEKLY -> Icons.Outlined.DateRange
                LinePart.HOURS -> Icons.Outlined.Schedule
                LinePart.CAP -> Icons.Outlined.Timer
                LinePart.BREAKS -> Icons.Outlined.LocalCafe
            },
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.padding(end = 8.dp).size(20.dp),
        )
        Text(
            line.label,
            style = MaterialTheme.typography.labelLarge,
            color = onTint,
            modifier = Modifier.width(LABEL_WIDTH).padding(end = 10.dp),
        )
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            when (line.change) {
                LineChange.SAME -> HoursText(AnnotatedString(line.value), body, onTint)
                LineChange.CHANGED -> HoursText(tokensText(line.tokens, onTint.copy(alpha = 0.75f)), body, onTint)
                LineChange.ADDED -> {
                    Badge(R.string.limit_line_new, colors.primary, colors.onPrimary)
                    HoursText(AnnotatedString(line.value), body.copy(fontWeight = FontWeight.ExtraBold), onTint, Modifier.padding(start = 6.dp))
                }
                LineChange.REMOVED -> {
                    Badge(R.string.limit_line_removed, colors.error, colors.onError)
                    HoursText(AnnotatedString(line.value), body.copy(textDecoration = TextDecoration.LineThrough), onTint, Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

/** Text with hours in it. Hours too wide for a line of their own break between their times ([breakWhereWide]). */
@Composable
internal fun HoursText(text: AnnotatedString, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val shown = remember(text, style, width, measurer) {
            text.breakWhereWide { measurer.measure(it, style, softWrap = false).size.width <= width }
        }
        Text(shown, style = style, color = color)
    }
}

/**
 * Lets the hours that don't [fit] on a line, such as "8:00 AM–10:00 AM", break after the dash. A time
 * that still doesn't fit can break before its AM or PM. Android breaks at neither by itself, and would
 * split inside "AM". Hours that fit stay whole. A zero-width space makes each break.
 */
internal fun AnnotatedString.breakWhereWide(fit: (AnnotatedString) -> Boolean): AnnotatedString = buildAnnotatedString {
    for (word in piecesAfter { it == ' ' }) {
        if (fit(word.trimmed())) {
            append(word)
            continue
        }
        word.piecesAfter { it == '–' }.forEachIndexed { i, time ->
            if (i > 0) append(BREAK)
            if (fit(time.trimmed())) append(time)
            else time.piecesAfter { it == '\u202F' || it == '\u00A0' }.forEachIndexed { k, part ->
                if (k > 0) append(BREAK)
                append(part)
            }
        }
    }
}

/** This text cut after each character that is an [end]. The pieces make the whole text again. */
private fun AnnotatedString.piecesAfter(end: (Char) -> Boolean): List<AnnotatedString> {
    val cuts = listOf(0) + indices.filter { end(this[it]) }.map { it + 1 } + length
    return cuts.distinct().zipWithNext { from, to -> subSequence(from, to) }
}

/** Without the space that ends it, which takes no room at the end of a line. */
private fun AnnotatedString.trimmed() = if (text.endsWith(' ')) subSequence(0, length - 1) else this

/** A zero-width space: a line can break here. */
private const val BREAK = "\u200B"

/** [tokens] as one text: what was struck in [struck], what will be in bold, a space after each struck piece. */
private fun tokensText(tokens: List<Token>, struck: Color) = buildAnnotatedString {
    tokens.forEachIndexed { i, token ->
        when (token.kind) {
            TokenKind.SAME -> append(token.text)
            TokenKind.OLD -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = struck)) { append(token.text) }
            TokenKind.NEW -> withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(token.text) }
        }
        if (token.kind == TokenKind.OLD && i < tokens.lastIndex && tokens[i + 1].text != ", ") append(" ")
    }
}

@Composable
private fun Badge(@StringRes text: Int, background: Color, content: Color) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.labelSmall,
        color = content,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.clip(MaterialTheme.shapes.extraLarge).background(background).padding(horizontal = 8.dp, vertical = 1.dp),
    )
}

/** Wide enough for "Hours, Sat" at the usual text size; longer labels wrap. */
private val LABEL_WIDTH = 96.dp

/** The height of the week in a request. */
private val REQUEST_WEEK_HEIGHT = 150.dp

/**
 * "The week if approved": the whole limit as asked, read only ([LimitWeek]). With the limit it
 * replaces ([previous]), it marks what changes. Screen readers hear its name, then each change
 * in [lines].
 */
@Composable
fun WeekIfApproved(limit: AppLimit, previous: AppLimit?, lines: List<LimitLine>, modifier: Modifier = Modifier) {
    val marks = remember(limit, previous) { previous?.let { weekMarks(it, limit) } }
    val title = stringResource(R.string.request_week_if_approved)
    val description = (listOf(title) + lines.filter { it.change != LineChange.SAME }.map { it.description }).joinToString(". ")
    LimitWeek(limit, modifier, height = REQUEST_WEEK_HEIGHT, description = description, marks = marks)
}

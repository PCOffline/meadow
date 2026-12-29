package dev.pcoffline.meadow.ui

import android.app.Application
import android.content.ContentResolver
import android.content.res.Resources
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalResources
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.TimeWindow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** "45m", "2h", "1h 30m". */
fun Resources.minutesText(minutes: Int): String = when {
    minutes <= 0 -> getString(R.string.duration_minutes, 0)
    minutes < 60 -> getString(R.string.duration_minutes, minutes)
    minutes % 60 == 0 -> getString(R.string.duration_hours, minutes / 60)
    else -> getString(R.string.duration_hours_minutes, minutes / 60, minutes % 60)
}

/** Time spent: like [minutesText], but "<1m" for a few seconds, and days and hours past a day. */
fun Resources.durationText(millis: Long): String {
    val minutes = (millis / 60_000L).toInt()
    val days = minutes / MINUTES_PER_DAY
    val hours = minutes % MINUTES_PER_DAY / 60
    return when {
        minutes == 0 && millis > 0 -> getString(R.string.duration_under_a_minute)
        days > 0 && hours > 0 -> getString(R.string.duration_days_hours, days, hours)
        days > 0 -> getString(R.string.duration_days, days)
        else -> minutesText(minutes)
    }
}

private const val MINUTES_PER_DAY = 24 * 60

/**
 * "30m a day and 3h a week", plus days with their own limit, the allowed hours, caps within
 * hours and breaks when there are any.
 */
fun Resources.limitText(
    dailyMinutes: Int,
    weeklyMinutes: Int,
    schedule: Schedule? = null,
    dayMinutes: Map<Int, Int> = emptyMap(),
    caps: List<TimeCap> = emptyList(),
    breaks: Breaks? = null,
): String {
    val minutes = when {
        dailyMinutes > 0 && weeklyMinutes > 0 ->
            getString(R.string.limit_daily_and_weekly, minutesText(dailyMinutes), minutesText(weeklyMinutes))
        dailyMinutes > 0 -> getString(R.string.limit_daily, minutesText(dailyMinutes))
        weeklyMinutes > 0 -> getString(R.string.limit_weekly, minutesText(weeklyMinutes))
        else -> null
    }
    val days = dayMinutes.toSortedMap().entries.groupBy({ it.value }, { it.key }).map { (m, d) ->
        getString(R.string.limit_on_days, if (m > 0) minutesText(m) else getString(R.string.limit_no_limit), daysText(d))
    }
    val hours = schedule?.let { scheduleText(it) }
    val capped = caps.map { getString(R.string.limit_cap, minutesText(it.minutes), capHoursText(it), daysText(it.days)) }
    val rests = breaks?.let { getString(R.string.limit_breaks, minutesText(it.afterMinutes), minutesText(it.restMinutes)) }
    val parts = listOfNotNull(minutes) + days + listOfNotNull(hours) + capped + listOfNotNull(rests)
    return parts.reduceOrNull { all, part -> getString(R.string.limit_and_hours, all, part) } ?: getString(R.string.limit_none)
}

fun Resources.limitText(limit: AppLimit): String =
    limitText(limit.dailyMinutes, limit.weeklyMinutes, limit.schedule, limit.dayMinutes, limit.caps, limit.breaks)

/** "every day", "on weekdays", "at weekends" or "on Mon, Wed". */
fun Resources.daysText(days: Collection<Int>): String {
    val sorted = days.distinct().sorted()
    return when (sorted) {
        (1..7).toList() -> getString(R.string.days_every)
        (1..5).toList() -> getString(R.string.days_weekdays)
        listOf(6, 7) -> getString(R.string.days_weekends)
        else -> getString(R.string.days_some, sorted.joinToString(", ") { shortDay(it) })
    }
}

/** "Mon". */
fun shortDay(day: Int): String = DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, Locale.getDefault())

/** How the phone writes a time: with 24 hours or 12, as the person set it, in the phone's language. */
object PhoneClock {
    @Volatile private var settings: ContentResolver? = null
    private val styles = ConcurrentHashMap<Pair<Locale, String>, DateTimeFormatter>()

    /** Follows the clock setting of [application]'s phone. When the person never set it, the language decides. */
    fun follow(application: Application) {
        settings = application.contentResolver
    }

    fun style(): DateTimeFormatter {
        val locale = Locale.getDefault()
        val hours = when (settings?.let { Settings.System.getString(it, Settings.System.TIME_12_24) }) {
            "24" -> "Hm"
            "12" -> "hm"
            else -> "jm"
        }
        return styles.getOrPut(locale to hours) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, hours), locale) }
    }
}

/** "10:00" or "10:00 AM", in the phone's own clock style. */
fun clockText(minuteOfDay: Int): String = LocalTime.of((minuteOfDay / 60) % 24, minuteOfDay % 60).format(PhoneClock.style())

/** "10:00–12:00, 18:00–22:00". */
fun Resources.windowsText(windows: List<TimeWindow>): String = when {
    windows.isEmpty() -> getString(R.string.schedule_day_off)
    windows == listOf(TimeWindow.ALL_DAY) -> getString(R.string.schedule_all_day)
    else -> windows.joinToString(", ") { getString(R.string.schedule_window, clockText(it.from), clockText(it.to)) }
}

/** A cap's hours: "10:00–16:00", or "22:00–02:00" past midnight. */
fun Resources.capHoursText(cap: TimeCap): String =
    if (cap.from == 0 && cap.to == TimeWindow.MINUTES_IN_DAY) {
        getString(R.string.schedule_all_day)
    } else {
        getString(R.string.schedule_window, clockText(cap.from), clockText(cap.to))
    }

/** "only 10:00–16:00", or "set hours on each day" when days differ. */
fun Resources.scheduleText(schedule: Schedule): String =
    if (schedule.sameEveryDay) {
        val windows = schedule.windowsOn(1)
        if (windows.isEmpty()) getString(R.string.schedule_never) else getString(R.string.schedule_only, windowsText(windows))
    } else {
        getString(R.string.schedule_by_day)
    }

/**
 * The time that a screen counts from when it names a time of day. It is the phone's clock. The
 * pull request pictures pin it, so a time on a screen is the same in two drawings.
 */
val LocalNow = staticCompositionLocalOf<() -> ZonedDateTime> { { ZonedDateTime.now() } }

/**
 * The time in epoch millis that an age such as "4 min. ago" counts to. It is the phone's clock.
 * The pull request pictures pin it to the start of the demo data, so that no age grows as they are drawn.
 */
val LocalAgesTo = staticCompositionLocalOf<() -> Long> { { System.currentTimeMillis() } }

/** When something [inMillis] from now opens, as a screen says it: counted from [LocalNow]. */
@Composable
@ReadOnlyComposable
fun opensAtText(inMillis: Long): String = opensAtText(inMillis, LocalNow.current())

/** "10:00", or "Mon 10:00" when it's not today. */
fun opensAtText(inMillis: Long, now: ZonedDateTime): String {
    val at = now.plus(java.time.Duration.ofMillis(inMillis))
    val time = at.format(PhoneClock.style())
    return if (at.toLocalDate() == now.toLocalDate()) time
    else at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + time
}

/** When something [inMillis] from now ends, less than a day away: "03:00", counted from [LocalNow]. */
@Composable
@ReadOnlyComposable
fun closesAtText(inMillis: Long): String =
    LocalNow.current().plus(java.time.Duration.ofMillis(inMillis)).let { clockText(it.hour * 60 + it.minute) }

/** A time to come: "Wed 00:00–03:00", or "today 22:00–23:00". On a short line it can break after the day and after the dash. */
fun Resources.openTimeText(open: OpenTime, today: LocalDate = Days.today()): String {
    val day = LocalDate.parse(open.day)
    val name = if (day == today) getString(R.string.open_later_on_today) else shortDay(day.dayOfWeek.value)
    fun clock(minute: Int) = clockText(minute).replace(' ', '\u00A0')
    return getString(R.string.open_later_when, name, clock(open.from), clock(open.to))
}

@Composable
@ReadOnlyComposable
fun openTimeText(open: OpenTime): String = LocalResources.current.openTimeText(open, LocalNow.current().toLocalDate())

/** Extra time, by the reason the app rested (#254): "15m more this week on YouTube". Matches the backend's summarize. */
private fun Resources.extraTimeSummary(request: LimitRequest, app: String): String {
    val time = minutesText(request.minutes)
    val from = request.capFrom
    val to = request.capTo
    return when (request.reasons.firstOrNull()) {
        RestReason.DAY -> getString(R.string.request_extra_day, time, app)
        RestReason.WEEK -> getString(R.string.request_extra_week, time, app)
        RestReason.HOURS -> getString(R.string.request_extra_hours, time, app)
        RestReason.CAP if from != null && to != null ->
            getString(R.string.request_extra_cap, time, app, getString(R.string.schedule_window, clockText(from), clockText(to)))
        RestReason.CAP -> getString(R.string.request_extra_cap_any, time, app)
        RestReason.BREAK -> getString(R.string.request_extra_break, time, app)
        null -> getQuantityString(R.plurals.request_extra_time, request.minutes, request.minutes, app)
    }
}

/** What was asked for, as a phrase: "15 more minutes on Instagram". */
fun Resources.requestSummary(request: LimitRequest, today: LocalDate = Days.today()): String {
    val app = request.appName ?: getString(R.string.request_an_app)
    return when (request.type) {
        RequestType.EXTRA_TIME -> extraTimeSummary(request, app)
        RequestType.OPEN_LATER -> request.open?.let { getString(R.string.request_open_later, app, openTimeText(it, today)) } ?: app
        RequestType.CHANGE_LIMIT ->
            getString(
                R.string.request_change_limit, app,
                limitText(request.dailyMinutes, request.weeklyMinutes, request.schedule, request.dayMinutes, request.caps, request.breaks),
            )
        RequestType.REMOVE_LIMIT -> getString(R.string.request_remove_limit, app)
        RequestType.DISABLE_STRICT_MODE -> getString(R.string.request_disable_strict_mode)
    }
}

@Composable
fun minutesText(minutes: Int): String = LocalResources.current.minutesText(minutes)

@Composable
fun durationText(millis: Long): String = LocalResources.current.durationText(millis)

@Composable
fun limitText(limit: AppLimit): String = LocalResources.current.limitText(limit)

@Composable
fun requestSummary(request: LimitRequest): String = LocalResources.current.requestSummary(request, LocalNow.current().toLocalDate())

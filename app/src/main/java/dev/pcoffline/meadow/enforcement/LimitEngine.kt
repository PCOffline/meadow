package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.SiteClock
import dev.pcoffline.meadow.data.Sites
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.data.dailyMinutesOn
import dev.pcoffline.meadow.usage.AppCatalog
import dev.pcoffline.meadow.usage.DailyTotals
import dev.pcoffline.meadow.usage.UsageHistory
import dev.pcoffline.meadow.usage.UsageTracker
import dev.pcoffline.meadow.usage.Visit
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * An app open for a time that a Bumblebee approved ahead: only its end, its own total and its own
 * breaks hold the app back.
 */
data class OpenNow(
    /** Until that time ends. */
    val endsInMs: Long,
    /** Time left of its own total; null without one. */
    val totalLeftMs: Long? = null,
    /** Time used of that total. */
    val usedMs: Long = 0L,
    val breaks: Breaks? = null,
    /** The app's own limit would let it stay open too, so its end doesn't rest the app. */
    val staysOpen: Boolean = false,
) {
    val leftMs: Long get() = minOf(endsInMs, totalLeftMs ?: Long.MAX_VALUE)
}

/** Where one limited app stands right now. */
data class AppBudget(
    val limit: AppLimit,
    val usedTodayMs: Long,
    val usedWeekMs: Long,
    val bonusTodayMinutes: Int,
    val bonusWeekMinutes: Int,
    /** An emergency unlock covering this app ends at this time; 0 when none is active. */
    val emergencyUntilMillis: Long = 0L,
    /** Outside the allowed hours right now. */
    val outsideHours: Boolean = false,
    /** Until the allowed hours end (or, outside them, start); null without a schedule. */
    val untilScheduleChangeMs: Long? = null,
    /** Extra time granted today that is still left for use outside the allowed hours. */
    val outsideHoursAllowanceMs: Long = 0L,
    /** Today's daily limit: the day's own, or the everyday one. 0 is none. */
    val dailyMinutesToday: Int = limit.dailyMinutes,
    /** Time left under the cap that decides, of those whose hours are on now ([decidingCap]); null when none is. */
    val capRemainingMs: Long? = null,
    /** Until that cap's hours end. */
    val untilCapEndsMs: Long? = null,
    /** That cap. Null too when two or more are used up: an ask is then for each of them. */
    val cap: TimeCap? = null,
    /** With breaks (#215): time left before a break, or of extra time during one; null without. */
    val breakLeftMs: Long? = null,
    /** When the break going on ends (epoch millis); 0 when none is. */
    val breakUntilMillis: Long = 0L,
    /** When the use in a row going on started (epoch millis); 0 between uses. */
    val useStartedAt: Long = 0L,
    /** Until today ends, and until the week of weekly limits ends; null when not known. */
    val untilDayEndsMs: Long? = null,
    val untilWeekEndsMs: Long? = null,
    /** Extra time granted today, whatever it is for. */
    val grantedTodayMinutes: Int = bonusTodayMinutes,
    /** How long the allowed hours stay closed after the rest that [askReasons] names first; 0 when they are open then. */
    val closedAfterRestMs: Long = 0L,
    /** Open now, for a time approved ahead; null when none is on. Its limits don't count until it ends. */
    val open: OpenNow? = null,
    /** The next time approved ahead that hasn't started. */
    val opensLater: OpenTime? = null,
    /** Until [opensLater] starts; null without one. */
    val opensLaterInMs: Long? = null,
) {
    val emergency: Boolean get() = emergencyUntilMillis > System.currentTimeMillis()

    val dailyAllowedMs: Long? =
        if (dailyMinutesToday > 0) (dailyMinutesToday + bonusTodayMinutes) * MINUTE else null
    val weeklyAllowedMs: Long? =
        if (limit.weeklyMinutes > 0) (limit.weeklyMinutes + bonusWeekMinutes) * MINUTE else null

    val dailyRemainingMs: Long? = dailyAllowedMs?.let { it - usedTodayMs }
    val weeklyRemainingMs: Long? = weeklyAllowedMs?.let { it - usedWeekMs }

    /** Time left before the tighter of the two limits is reached. */
    private val ownRemainingMs: Long =
        listOfNotNull(dailyRemainingMs, weeklyRemainingMs).minOrNull()?.coerceAtLeast(0) ?: Long.MAX_VALUE

    /** The same, or what is left of a time approved ahead while one is on. */
    private val limitRemainingMs: Long = open?.leftMs ?: ownRemainingMs

    /** The breaks that hold now: those of a time approved ahead while one is on, else the limit's. */
    val breaksNow: Breaks? get() = if (open != null) open.breaks else limit.breaks

    /** All the time today allows, spent or not; null when only the hours limit the app. */
    val allowedTodayMs: Long? = if (ownRemainingMs == Long.MAX_VALUE) null else usedTodayMs + ownRemainingMs

    /**
     * Time left before the app rests: the tighter limit, the end of the allowed hours, or a cap
     * within hours. Extra time granted today can also be spent outside the hours.
     */
    val remainingMs: Long = when {
        outsideHours -> minOf(limitRemainingMs, outsideHoursAllowanceMs.coerceAtLeast(0))
        untilScheduleChangeMs != null -> minOf(limitRemainingMs, untilScheduleChangeMs + outsideHoursAllowanceMs.coerceAtLeast(0))
        else -> limitRemainingMs
    }.let { if (capRemainingMs != null) minOf(it, capRemainingMs.coerceAtLeast(0)) else it }
        .let { if (breakLeftMs != null) minOf(it, breakLeftMs.coerceAtLeast(0)) else it }

    /** Resting because of the hours, not because the time ran out. */
    val restingByHours: Boolean get() = outsideHours && limitRemainingMs > 0 && remainingMs <= 0

    /** Resting until a cap's hours end, with time left in the day. */
    val restingByCap: Boolean
        get() = !restingByHours && capRemainingMs != null && capRemainingMs <= 0 && limitRemainingMs > 0 && !emergency

    /** On a break (#215), with time left in the day and the hours open. */
    val restingByBreak: Boolean
        get() = !restingByHours && !restingByCap && breakUntilMillis > 0L && (breakLeftMs ?: 0L) <= 0L &&
            limitRemainingMs > 0 && (capRemainingMs ?: 1L) > 0 && !emergency

    /** Resting for now, to wake later today or another day: not because the time ran out. */
    val sleeping: Boolean get() = (restingByHours && !emergency) || restingByCap || restingByBreak

    /**
     * When a resting app opens again, from now: when the last of its rests ends or, when the
     * allowed hours are closed then, at their next start. A time approved ahead opens it sooner when
     * it starts before that. Null when nothing changes within a week.
     * Each text that says when an app opens uses this: the end of one limit doesn't open the app
     * while another one rests it.
     */
    val wakesInMs: Long?
        get() = listOfNotNull(limitWakesInMs, opensLaterInMs).minOrNull()

    /** The same by the app's limit alone. */
    private val limitWakesInMs: Long?
        get() = askReasons.firstOrNull()?.let { endsInMs(it) }?.let { it + closedAfterRestMs }?.takeIf { it < Long.MAX_VALUE / 4 }

    /** A time approved ahead opens the app before its own limit does. */
    val approvedFirst: Boolean get() = opensLaterInMs != null && opensLaterInMs < (limitWakesInMs ?: Long.MAX_VALUE)

    /** Today's time is used, and no hours are open tomorrow. */
    val opensAfterTomorrow: Boolean get() = askReasons.firstOrNull() == RestReason.DAY && closedAfterRestMs >= DAY

    /**
     * The garden says the time until a break: in a use, when the break comes before the day's or
     * week's time runs out, and at any time when nothing else bounds the day (#215).
     */
    val showsBreak: Boolean
        get() = breakComesFirst || (
            breakLeftMs != null && breakUntilMillis == 0L && allowedTodayMs == null &&
                untilScheduleChangeMs == null && capRemainingMs == null && !emergency
            )

    /** In a use, the next break comes before the day's or week's time runs out (#215). */
    val breakComesFirst: Boolean
        get() = useStartedAt > 0L && breakLeftMs != null && breakLeftMs > 0 && breakLeftMs <= remainingMs &&
            breakLeftMs < limitRemainingMs && !emergency

    val exhausted: Boolean get() = remainingMs <= 0 && !emergency

    /** True when the weekly limit, not the daily one, is the one that runs out first. */
    val weeklyIsTighter: Boolean =
        weeklyRemainingMs != null && (dailyRemainingMs == null || weeklyRemainingMs < dailyRemainingMs)

    /**
     * Each limit that the app has on now, with its time left before it rests the app (#254). The
     * hours' time runs to their end, with the extra time to spend outside them.
     */
    internal val leftByReason: Map<RestReason, Long>
        get() = buildMap {
            if (open == null) {
                dailyRemainingMs?.let { put(RestReason.DAY, it) }
                weeklyRemainingMs?.let { put(RestReason.WEEK, it) }
            }
            val allowance = outsideHoursAllowanceMs.coerceAtLeast(0L)
            if (outsideHours) put(RestReason.HOURS, allowance) else untilScheduleChangeMs?.let { put(RestReason.HOURS, it + allowance) }
            capRemainingMs?.let { put(RestReason.CAP, it) }
            breakLeftMs?.let { put(RestReason.BREAK, it) }
        }

    /** When the rest for [reason] ends, from now; null when not known. */
    internal fun endsInMs(reason: RestReason): Long? = when (reason) {
        RestReason.DAY -> untilDayEndsMs
        RestReason.WEEK -> untilWeekEndsMs
        RestReason.HOURS -> untilScheduleChangeMs
        RestReason.CAP -> untilCapEndsMs
        RestReason.BREAK -> (breakUntilMillis - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    /**
     * What to ask a Bumblebee for (#254): each limit that rests the app now, the one that ends last
     * first. A yes raises each of them, so that it opens the app. An app that isn't resting asks
     * for the limit that rests it next. Empty when no limit can rest it.
     */
    val askReasons: List<RestReason>
        get() {
            val left = leftByReason
            val resting = left.filterValues { it <= 0L }.keys
            if (resting.isNotEmpty()) {
                return resting.sortedWith(compareByDescending<RestReason> { endsInMs(it) ?: 0L }.thenBy { TIE_ORDER.indexOf(it) })
            }
            val next = left.entries.filter { it.value < Long.MAX_VALUE / 4 }.minWithOrNull(
                compareBy<Map.Entry<RestReason, Long>> { it.value }.thenBy { TIE_ORDER.indexOf(it.key) },
            )
            return listOfNotNull(next?.key)
        }

    /** What rests an open app next, breaks aside; null when nothing limits it now. */
    val nextRest: RestReason?
        get() = leftByReason.filter { (reason, left) -> reason != RestReason.BREAK && left < Long.MAX_VALUE / 4 }.entries
            .minWithOrNull(compareBy<Map.Entry<RestReason, Long>> { it.value }.thenBy { TIE_ORDER.indexOf(it.key) })?.key

    /** 0 = untouched, 1 = used up. Drives how bloomed each flower looks. */
    val usedFraction: Float
        get() {
            // A time approved ahead uses up only its own total.
            if (open != null) return open.totalLeftMs?.let { open.usedMs.toFloat() / (open.usedMs + it) } ?: 0f
            val daily = dailyAllowedMs?.let { usedTodayMs.toFloat() / it.coerceAtLeast(1) }
            val weekly = weeklyAllowedMs?.let { usedWeekMs.toFloat() / it.coerceAtLeast(1) }
            return (listOfNotNull(daily, weekly).maxOrNull() ?: 0f).coerceIn(0f, 1f)
        }

    companion object {
        const val MINUTE = 60_000L
        private const val DAY = 24 * 60 * MINUTE

        /** Of two limits whose rests end at the same time, the one to name first. */
        private val TIE_ORDER = listOf(RestReason.WEEK, RestReason.DAY, RestReason.HOURS, RestReason.CAP, RestReason.BREAK)
    }
}

/**
 * With how long the hours stay closed after the app's rest, seen from [now]. Extra time for outside
 * the hours is today's: with some left, a rest that ends today opens the app whatever the hours.
 */
internal fun AppBudget.withHoursAfterRest(now: ZonedDateTime): AppBudget {
    val schedule = limit.schedule ?: return this
    val ends = askReasons.firstOrNull()?.let { endsInMs(it) }?.takeIf { it < Long.MAX_VALUE / 4 } ?: return this
    if (outsideHoursAllowanceMs > 0 && ends < (untilDayEndsMs ?: 0L)) return this
    // The ends count from whole milliseconds. With the rest of the clock's time, a closed day is just short of 24h.
    val end = now.truncatedTo(ChronoUnit.MILLIS).plus(Duration.ofMillis(ends))
    return copy(closedAfterRestMs = schedule.closedFrom(end)?.toMillis() ?: (Long.MAX_VALUE / 2))
}

/** A cap whose hours are on: when they end (epoch millis), and the time left in it. */
internal data class CapOn(val cap: TimeCap, val endsAt: Long, val leftMs: Long)

/** The cap that decides: of the used-up ones, the one that ends last. When none is used up, the tightest. */
internal fun decidingCap(on: List<CapOn>): CapOn =
    on.filter { it.leftMs <= 0 }.maxByOrNull { it.endsAt } ?: on.minBy { it.leftMs }

/**
 * Turns committed limits, approved grants and measured usage into budgets.
 * Usage is re-measured at most every [REFRESH_MS]; in between, the time the current
 * foreground app has been open is added on top so countdowns stay accurate. A limited app counts
 * while it is visible: also under another window, in split screen and in picture-in-picture
 * (#243). Its time today is the larger of that and Android's own daily total. Websites' time comes
 * from [sites], measured as it goes, and only counts toward their own limits (it's already part
 * of the browser's time).
 */
class LimitEngine(
    private val store: LocalStore,
    private val tracker: UsageTracker,
    private val history: UsageHistory,
    private val catalog: AppCatalog,
    private val sites: SiteClock,
) {
    private var todayKey: String = ""
    private var todayUsage: Map<String, Long> = emptyMap()

    // The limited apps' visible time today, as the log counts it, for the time outside the allowed hours.
    private var visibleToday: Map<String, Long> = emptyMap()
    private var measuredAt = 0L
    private var earlierThisWeek: Map<String, Long> = emptyMap()
    private var weekMeasuredFor = ""

    @Volatile private var foregroundPackage: String? = null
    @Volatile private var foregroundSince = 0L

    fun setForeground(packageName: String?) {
        if (packageName == foregroundPackage) return
        foregroundPackage = packageName
        foregroundSince = System.currentTimeMillis()
    }

    /** Phone and emergency apps, launchers and the system UI are never limited, whatever is stored. */
    fun limitFor(packageName: String): AppLimit? {
        if (!limitable(packageName)) return null
        return store.limits.value.firstOrNull { it.packageName == packageName }
    }

    private fun limitable(packageName: String): Boolean =
        packageName !in catalog.essentialPackages() && packageName !in catalog.homePackages()

    fun budget(packageName: String, forceRefresh: Boolean = false): AppBudget? {
        val limit = limitFor(packageName) ?: return null
        return computeBudgets(listOf(limit), forceRefresh).firstOrNull()
    }

    fun budgets(forceRefresh: Boolean = false): List<AppBudget> =
        computeBudgets(store.limits.value.filter { limitable(it.packageName) }, forceRefresh)

    /** Today's usage per app, measured fresh enough for display. */
    @Synchronized
    fun todayUsage(forceRefresh: Boolean = false): Map<String, Long> {
        refresh(forceRefresh)
        val extra = foregroundExtra()
        val pkg = foregroundPackage
        return if (pkg != null && extra > 0) todayUsage + (pkg to ((todayUsage[pkg] ?: 0L) + extra)) else todayUsage
    }

    @Synchronized
    private fun computeBudgets(limits: List<AppLimit>, forceRefresh: Boolean): List<AppBudget> {
        if (limits.isEmpty()) return emptyList()
        refresh(forceRefresh)
        val today = Days.today()
        val key = Days.key(today)
        val grants = store.grants.value
        val needsWeek = limits.any { it.weeklyMinutes > 0 }
        val week = store.weekRule.value
        if (needsWeek && weekMeasuredFor != key) {
            val start = week.limitStart(today)
            val totals = HashMap<String, Long>()
            if (start.isBefore(today)) {
                history.range(start, today.minusDays(1)).forEach { (_, day) ->
                    day?.forEach { (pkg, ms) -> totals[pkg] = (totals[pkg] ?: 0L) + ms }
                }
            }
            earlierThisWeek = totals
            // Without usage access the days read as empty. Once it is on, they are read again.
            if (tracker.hasPermission()) weekMeasuredFor = key
        }
        val extra = foregroundExtra()
        val emergency = store.emergency.value
        val now = ZonedDateTime.now()
        val dayOfWeek = today.dayOfWeek.value
        val minuteNow = now.hour * 60 + now.minute
        val nowMillis = now.toInstant().toEpochMilli()
        val todayStart = Days.startMillis(today)
        val anySite = limits.any { Sites.isSite(it.packageName) }
        val siteToday = if (anySite) sites.usageBetween(todayStart, nowMillis) else emptyMap()
        val siteEarlier = if (anySite && needsWeek) {
            sites.usageBetween(Days.startMillis(week.limitStart(today)), todayStart)
        } else {
            emptyMap()
        }
        val weekStart = week.limitStart(today)
        val nextWeek = (1L..7L).map(today::plusDays).first { week.limitStart(it) != weekStart }
        return limits.map { limit ->
            val pkg = limit.packageName
            val site = Sites.isSite(pkg)
            val usedToday = if (site) siteToday[pkg].orZero() else (todayUsage[pkg] ?: 0L) + if (pkg == foregroundPackage) extra else 0L
            // Each grant raises only the limits it is for (#254).
            val todays = grants.filter { it.packageName == pkg && it.dayKey == key }
            val bonusToday = todays.bonus(RestReason.DAY)
            // An answer after midnight to a request from before it counts for the day of the answer.
            val bonusHours = grants.filter { it.packageName == pkg && (it.dayKey == key || it.atMillis >= todayStart) }.bonus(RestReason.HOURS)
            val schedule = limit.schedule
            val outside = schedule != null && !schedule.allows(now)
            AppBudget(
                limit = limit,
                usedTodayMs = usedToday,
                usedWeekMs = (if (site) siteEarlier[pkg] else earlierThisWeek[pkg]).orZero() + usedToday,
                bonusTodayMinutes = bonusToday,
                bonusWeekMinutes = grants.filter { grant ->
                    grant.packageName == pkg && Days.parse(grant.dayKey)?.let { week.limitStart(it) == weekStart } == true
                }.bonus(RestReason.WEEK),
                emergencyUntilMillis = emergency?.takeIf { it.covers(pkg) }?.untilMillis ?: 0L,
                outsideHours = outside,
                untilScheduleChangeMs = schedule?.let { it.untilChange(now)?.toMillis() ?: Long.MAX_VALUE / 2 },
                outsideHoursAllowanceMs = if (schedule == null || bonusHours == 0) 0L else {
                    // Android's daily totals don't say when in the day the time was used: the log does.
                    val logged = if (site) usedToday else visibleToday[pkg].orZero() + if (pkg == foregroundPackage) extra else 0L
                    val outsideUsed = logged - insideHoursToday(schedule, pkg) -
                        if (pkg == foregroundPackage && !outside && !site) extra else 0L
                    bonusHours * AppBudget.MINUTE - outsideUsed.coerceAtLeast(0L)
                },
                dailyMinutesToday = limit.dailyMinutesOn(dayOfWeek),
                untilDayEndsMs = Days.startMillis(today.plusDays(1)) - nowMillis,
                untilWeekEndsMs = Days.startMillis(nextWeek) - nowMillis,
                grantedTodayMinutes = todays.sumOf { it.minutes },
            ).withCaps(limit, dayOfWeek, minuteNow, now, grants.filter { it.packageName == pkg }, if (pkg == foregroundPackage && !site) extra else 0L)
                .withBreaks(limit, grants, nowMillis, todayStart, if (pkg == foregroundPackage && !site) extra else 0L)
                .withHoursAfterRest(now)
                .withOpenTime(grants, now, todayStart, if (pkg == foregroundPackage && !site) extra else 0L)
        }
    }

    /**
     * Breaks (#215): where the use in a row stands, from the app's visits since
     * [Breaks.LOOKBACK_MS] before today (read with today's usage), and the extra time granted. A
     * website's visits are its own.
     */
    private fun AppBudget.withBreaks(limit: AppLimit, grants: List<Grant>, nowMillis: Long, todayStart: Long, extra: Long): AppBudget {
        val breaks = limit.breaks ?: return this
        val pkg = limit.packageName
        return withBreakState(BreakClock.state(breaks, visitsOf(pkg, nowMillis, todayStart, extra), breakGrants(grants, pkg), nowMillis))
    }

    private fun AppBudget.withBreakState(state: BreakState?): AppBudget =
        copy(breakLeftMs = state?.leftMs, breakUntilMillis = state?.breakUntil ?: 0L, useStartedAt = state?.useStartedAt ?: 0L)

    /** [pkg]'s visits since [Breaks.LOOKBACK_MS] before today, up to now. */
    private fun visitsOf(pkg: String, nowMillis: Long, todayStart: Long, extra: Long): List<Visit> {
        if (Sites.isSite(pkg)) return sites.visitsSince(pkg, todayStart - Breaks.LOOKBACK_MS)
        val measured = visitsIn(todayStart)[pkg].orEmpty()
        // The time on screen since usage was last measured goes on the last visit, or makes one.
        return if (extra <= 0L) measured
        else if (measured.lastOrNull()?.end == measuredAt) measured.dropLast(1) + measured.last().copy(end = nowMillis)
        else measured + Visit(nowMillis - extra, nowMillis)
    }

    /**
     * A time approved ahead. While it is on, it stands in for the whole limit: the day's and week's
     * time, the hours, the caps and the breaks. Only its own total and breaks hold the app back,
     * counted from its start. When its total is used up, the limit holds again.
     */
    private fun AppBudget.withOpenTime(grants: List<Grant>, now: ZonedDateTime, todayStart: Long, extra: Long): AppBudget {
        val pkg = limit.packageName
        val at = now.toInstant().toEpochMilli()
        val times = grants.filter { it.packageName == pkg }.mapNotNull { it.open }
        val next = times.filter { it.startMillis(now.zone) > at }.minByOrNull { it.startMillis(now.zone) }
        val own = copy(opensLater = next, opensLaterInMs = next?.let { it.startMillis(now.zone) - at })
        val time = times.firstOrNull { at >= it.startMillis(now.zone) && at < it.endMillis(now.zone) } ?: return own
        val start = time.startMillis(now.zone)
        val end = time.endMillis(now.zone)
        val used = time.totalMinutes?.let { usageIn(listOf(start to end), pkg) + extra } ?: 0L
        val totalLeft = time.totalMinutes?.let { it * AppBudget.MINUTE - used }
        if (totalLeft != null && totalLeft <= 0L) return own
        val breakState = time.breaks?.let { breaks ->
            val visits = visitsOf(pkg, at, todayStart, extra).filter { it.end > start }.map { it.copy(start = maxOf(it.start, start)) }
            BreakClock.state(breaks, visits, breakGrants(grants, pkg), at)
        }
        val breakEnds = (breakState?.breakUntil ?: 0L) - at
        return own.copy(
            // A break that goes on past this time's end: the app's own limit decides from then.
            closedAfterRestMs = when {
                breakEnds < end - at -> 0L
                own.exhausted -> ((own.wakesInMs ?: (Long.MAX_VALUE / 2)) - breakEnds).coerceAtLeast(0L)
                else -> limit.schedule?.let { it.closedFrom(now.plus(Duration.ofMillis(breakEnds)))?.toMillis() ?: (Long.MAX_VALUE / 2) } ?: 0L
            },
            outsideHours = false, untilScheduleChangeMs = null, outsideHoursAllowanceMs = 0L,
            capRemainingMs = null, untilCapEndsMs = null, cap = null,
            open = OpenNow(endsInMs = end - at, totalLeftMs = totalLeft, usedMs = used, breaks = time.breaks, staysOpen = !own.exhausted),
        ).withBreakState(breakState)
    }

    private var visits: Map<String, List<Visit>> = emptyMap()
    private var visitsMeasuredAt = 0L

    /** Each app's visits since [Breaks.LOOKBACK_MS] before [todayStart], measured with usage and cached alongside it. */
    private fun visitsIn(todayStart: Long): Map<String, List<Visit>> {
        if (visitsMeasuredAt != measuredAt) {
            visits = tracker.visibleVisitsAround(todayStart, measuredAt)
            visitsMeasuredAt = measuredAt
        }
        return visits
    }

    /**
     * The cap on now that decides ([decidingCap]), with the extra time for it on top (from [grants]:
     * today's, and those given since it started). A cap past midnight counts use from its start the
     * day before.
     */
    private fun AppBudget.withCaps(limit: AppLimit, dayOfWeek: Int, minuteNow: Int, now: ZonedDateTime, grants: List<Grant>, extra: Long): AppBudget {
        val today = now.toLocalDate()
        val on = limit.caps.mapNotNull { cap -> cap.startedDaysBack(dayOfWeek, minuteNow)?.let { cap to today.minusDays(it.toLong()) } }
        if (on.isEmpty()) return this
        val pkg = limit.packageName
        val caps = on.map { (cap, day) ->
            val from = TimeWindow.edge(day, cap.from, now.zone).toInstant().toEpochMilli()
            val to = TimeWindow.edge(day, cap.to, now.zone).toInstant().toEpochMilli()
            val used = usageIn(listOf(from to to), pkg) + extra
            // A grant for a cap names its hours; one from before reasons is for each cap.
            val given = grants.filter { it.dayKey == Days.key(today) || it.atMillis >= from }
            val bonus = given.filter { it.capFrom == null || (it.capFrom == cap.from && it.capTo == cap.to) }.bonus(RestReason.CAP)
            CapOn(cap, to, (cap.minutes + bonus) * AppBudget.MINUTE - used)
        }
        val (cap, endsAt, left) = decidingCap(caps)
        val ends = (endsAt - now.toInstant().toEpochMilli()).coerceAtLeast(0L)
        val oneUsed = caps.count { it.leftMs <= 0 } < 2
        return copy(capRemainingMs = left, untilCapEndsMs = ends, cap = if (oneUsed) cap else null)
    }

    private var inSpans: Map<List<Pair<Long, Long>>, Map<String, Long>> = emptyMap()
    private var inSpansMeasuredAt = 0L

    /** Today's usage inside the allowed hours, measured with usage and cached alongside it. */
    private fun insideHoursToday(schedule: Schedule, pkg: String): Long {
        val today = Days.today()
        val zone = ZoneId.systemDefault()
        val spans = schedule.windowsOn(today.dayOfWeek.value).map { w ->
            TimeWindow.edge(today, w.from, zone).toInstant().toEpochMilli() to TimeWindow.edge(today, w.to, zone).toInstant().toEpochMilli()
        }
        return usageIn(spans, pkg)
    }

    /** [pkg]'s usage within [spans] (start to end, in epoch millis): a site's as measured so far, an app's as last measured. */
    private fun usageIn(spans: List<Pair<Long, Long>>, pkg: String): Long {
        if (!Sites.isSite(pkg)) return usageIn(spans)[pkg].orZero()
        val now = System.currentTimeMillis()
        return spans.sumOf { (from, to) -> if (from >= now) 0L else sites.usageBetween(from, minOf(to, now))[pkg].orZero() }
    }

    /** Usage within [spans], measured with usage and cached alongside it. */
    private fun usageIn(spans: List<Pair<Long, Long>>): Map<String, Long> {
        if (inSpansMeasuredAt != measuredAt) {
            inSpans = emptyMap()
            inSpansMeasuredAt = measuredAt
        }
        return inSpans[spans] ?: run {
            val totals = HashMap<String, Long>()
            for ((from, to) in spans) {
                if (from >= measuredAt) continue
                tracker.visibleBetween(from, minOf(to, measuredAt))
                    .forEach { (p, ms) -> totals[p] = totals[p].orZero() + ms }
            }
            totals.also { inSpans = inSpans + (spans to it) }
        }
    }

    private fun Long?.orZero() = this ?: 0L

    private fun refresh(force: Boolean) {
        val now = System.currentTimeMillis()
        val key = Days.todayKey()
        if (key == todayKey && freshEnough(now - measuredAt, force)) return
        val today = Days.today()
        val start = Days.startMillis(today)
        val logged = tracker.usageBetween(start, now).orEmpty()
        val limited = store.limits.value.map { it.packageName }.filter { !Sites.isSite(it) && limitable(it) }.toSet()
        visibleToday = if (limited.isEmpty()) emptyMap() else tracker.visibleBetween(start, now).filterKeys { it in limited }
        val raised = if (limited.isEmpty()) emptyMap() else {
            DailyTotals.raised(logged, DailyTotals.largest(visibleToday, tracker.androidToday(start, now).orEmpty()), limited)
        }
        todayUsage = logged + raised
        // The week's limits and Stats count the same time on the days after.
        if (raised.isNotEmpty()) history.counted(today, raised)
        todayKey = key
        measuredAt = now
    }

    /** Time the current app has been open since usage was last measured. */
    private fun foregroundExtra(): Long {
        if (foregroundPackage == null || measuredAt == 0L) return 0L
        val from = maxOf(measuredAt, foregroundSince)
        return (System.currentTimeMillis() - from).coerceAtLeast(0L)
    }

    /** The minutes of these grants that raise the limit that [reason] names. */
    private fun List<Grant>.bonus(reason: RestReason): Int = filter { it.covers(reason) }.sumOf { it.minutes }

    companion object {
        const val REFRESH_MS = 20_000L

        const val FORCED_REFRESH_MS = 1_000L

        /** [pkg]'s grants that can end a break (#254), as when each was granted and how long it is. A grant's time is known once stored. */
        internal fun breakGrants(grants: List<Grant>, pkg: String): List<Pair<Long, Long>> =
            grants.filter { it.packageName == pkg && it.atMillis > 0L && it.covers(RestReason.BREAK) }
                .map { it.atMillis to it.minutes * AppBudget.MINUTE }

        /**
         * Whether usage measured [ageMs] ago still serves. A forced read is fresh enough for a
         * moment too: reading the day's whole usage log is heavy for the phone, and several askers
         * can each want it "now" at once (#106). A clock set back makes the age negative, and then
         * usage is measured again.
         */
        internal fun freshEnough(ageMs: Long, force: Boolean): Boolean =
            ageMs in 0 until (if (force) FORCED_REFRESH_MS else REFRESH_MS)
    }
}

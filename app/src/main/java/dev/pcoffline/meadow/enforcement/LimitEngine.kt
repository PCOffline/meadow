package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.SiteClock
import dev.pcoffline.meadow.data.Sites
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.data.dailyMinutesOn
import dev.pcoffline.meadow.usage.AppCatalog
import dev.pcoffline.meadow.usage.UsageHistory
import dev.pcoffline.meadow.usage.UsageTracker
import dev.pcoffline.meadow.usage.Visit
import java.time.ZoneId
import java.time.ZonedDateTime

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
    /** Time left under the tightest cap whose hours are on now; null when none is. */
    val capRemainingMs: Long? = null,
    /** Until that cap's hours end. */
    val untilCapEndsMs: Long? = null,
    /** That cap. */
    val cap: TimeCap? = null,
    /** With breaks (#215): time left before a break, or of extra time during one; null without. */
    val breakLeftMs: Long? = null,
    /** When the break going on ends (epoch millis); 0 when none is. */
    val breakUntilMillis: Long = 0L,
    /** When the use in a row going on started (epoch millis); 0 between uses. */
    val useStartedAt: Long = 0L,
) {
    val emergency: Boolean get() = emergencyUntilMillis > System.currentTimeMillis()

    val dailyAllowedMs: Long? =
        if (dailyMinutesToday > 0) (dailyMinutesToday + bonusTodayMinutes) * MINUTE else null
    val weeklyAllowedMs: Long? =
        if (limit.weeklyMinutes > 0) (limit.weeklyMinutes + bonusWeekMinutes) * MINUTE else null

    val dailyRemainingMs: Long? = dailyAllowedMs?.let { it - usedTodayMs }
    val weeklyRemainingMs: Long? = weeklyAllowedMs?.let { it - usedWeekMs }

    /** Time left before the tighter of the two limits is reached. */
    private val limitRemainingMs: Long =
        listOfNotNull(dailyRemainingMs, weeklyRemainingMs).minOrNull()?.coerceAtLeast(0) ?: Long.MAX_VALUE

    /** All the time today allows, spent or not; null when only the hours limit the app. */
    val allowedTodayMs: Long? = if (limitRemainingMs == Long.MAX_VALUE) null else usedTodayMs + limitRemainingMs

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

    /** When a sleeping app wakes, from now; null when nothing changes within a week. */
    val wakesInMs: Long?
        get() = when {
            restingByBreak -> (breakUntilMillis - System.currentTimeMillis()).coerceAtLeast(0L)
            restingByCap -> untilCapEndsMs
            else -> untilScheduleChangeMs
        }?.takeIf { it < Long.MAX_VALUE / 4 }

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

    /** 0 = untouched, 1 = used up. Drives how bloomed each flower looks. */
    val usedFraction: Float
        get() {
            val daily = dailyAllowedMs?.let { usedTodayMs.toFloat() / it.coerceAtLeast(1) }
            val weekly = weeklyAllowedMs?.let { usedWeekMs.toFloat() / it.coerceAtLeast(1) }
            return (listOfNotNull(daily, weekly).maxOrNull() ?: 0f).coerceIn(0f, 1f)
        }

    companion object {
        const val MINUTE = 60_000L
    }
}

/**
 * Turns committed limits, approved grants and measured usage into budgets.
 * Usage is re-measured at most every [REFRESH_MS]; in between, the time the current
 * foreground app has been open is added on top so countdowns stay accurate. Websites' time comes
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
            weekMeasuredFor = key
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
        return limits.map { limit ->
            val pkg = limit.packageName
            val site = Sites.isSite(pkg)
            val usedToday = if (site) siteToday[pkg].orZero() else (todayUsage[pkg] ?: 0L) + if (pkg == foregroundPackage) extra else 0L
            val bonusToday = grants.bonus(pkg) { it == key }
            val schedule = limit.schedule
            val outside = schedule != null && !schedule.allows(now)
            AppBudget(
                limit = limit,
                usedTodayMs = usedToday,
                usedWeekMs = (if (site) siteEarlier[pkg] else earlierThisWeek[pkg]).orZero() + usedToday,
                bonusTodayMinutes = bonusToday,
                bonusWeekMinutes = grants.bonus(pkg) { dayKey ->
                    Days.parse(dayKey)?.let { week.limitStart(it) == week.limitStart(today) } == true
                },
                emergencyUntilMillis = emergency?.takeIf { it.covers(pkg) }?.untilMillis ?: 0L,
                outsideHours = outside,
                untilScheduleChangeMs = schedule?.let { it.untilChange(now)?.toMillis() ?: Long.MAX_VALUE / 2 },
                outsideHoursAllowanceMs = if (schedule == null || bonusToday == 0) 0L else {
                    val outsideUsed = usedToday - insideHoursToday(schedule, pkg) -
                        if (pkg == foregroundPackage && !outside && !site) extra else 0L
                    bonusToday * AppBudget.MINUTE - outsideUsed.coerceAtLeast(0L)
                },
                dailyMinutesToday = limit.dailyMinutesOn(dayOfWeek),
            ).withCaps(limit, dayOfWeek, minuteNow, now, bonusToday, if (pkg == foregroundPackage && !site) extra else 0L)
                .withBreaks(limit, grants, nowMillis, todayStart, if (pkg == foregroundPackage && !site) extra else 0L)
        }
    }

    /**
     * Breaks (#215): where the use in a row stands, from the app's visits since 3 hours before
     * today (read with today's usage), and the extra time granted. A website's visits are its own.
     */
    private fun AppBudget.withBreaks(limit: AppLimit, grants: List<Grant>, nowMillis: Long, todayStart: Long, extra: Long): AppBudget {
        val breaks = limit.breaks ?: return this
        val pkg = limit.packageName
        val visits = if (Sites.isSite(pkg)) {
            sites.visitsSince(pkg, todayStart - BREAK_LOOKBACK_MS)
        } else {
            val measured = visitsIn(todayStart)[pkg].orEmpty()
            // The time on screen since usage was last measured goes on the last visit, or makes one.
            if (extra <= 0L) measured
            else if (measured.lastOrNull()?.end == measuredAt) measured.dropLast(1) + measured.last().copy(end = nowMillis)
            else measured + Visit(nowMillis - extra, nowMillis)
        }
        val granted = grants.filter { it.packageName == pkg && it.atMillis > 0L }.map { it.atMillis to it.minutes * AppBudget.MINUTE }
        val state = BreakClock.state(breaks, visits, granted, nowMillis)
        return copy(breakLeftMs = state.leftMs, breakUntilMillis = state.breakUntil, useStartedAt = state.useStartedAt)
    }

    private var visits: Map<String, List<Visit>> = emptyMap()
    private var visitsMeasuredAt = 0L

    /** Each app's visits since 3 hours before [todayStart], measured with usage and cached alongside it. */
    private fun visitsIn(todayStart: Long): Map<String, List<Visit>> {
        if (visitsMeasuredAt != measuredAt) {
            visits = tracker.visitsAround(todayStart, measuredAt)
            visitsMeasuredAt = measuredAt
        }
        return visits
    }

    /**
     * The tightest cap on now, with the day's extra time on top; all caps apply, so the tightest
     * decides. A cap past midnight counts use from its start the day before.
     */
    private fun AppBudget.withCaps(limit: AppLimit, dayOfWeek: Int, minuteNow: Int, now: ZonedDateTime, bonus: Int, extra: Long): AppBudget {
        val today = now.toLocalDate()
        val on = limit.caps.mapNotNull { cap -> cap.startedDaysBack(dayOfWeek, minuteNow)?.let { cap to today.minusDays(it.toLong()) } }
        if (on.isEmpty()) return this
        val pkg = limit.packageName
        val (cap, endsAt, left) = on.map { (cap, day) ->
            val from = TimeWindow.edge(day, cap.from, now.zone).toInstant().toEpochMilli()
            val to = TimeWindow.edge(day, cap.to, now.zone).toInstant().toEpochMilli()
            val used = usageIn(listOf(from to to), pkg) + extra
            Triple(cap, to, (cap.minutes + bonus) * AppBudget.MINUTE - used)
        }.minBy { it.third }
        val ends = endsAt - now.toInstant().toEpochMilli()
        return copy(capRemainingMs = left, untilCapEndsMs = ends.coerceAtLeast(0L), cap = cap)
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
                tracker.usageBetween(from, minOf(to, measuredAt)).orEmpty()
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
        todayUsage = tracker.usageBetween(Days.startMillis(today), now).orEmpty()
        todayKey = key
        measuredAt = now
    }

    /** Time the current app has been open since usage was last measured. */
    private fun foregroundExtra(): Long {
        if (foregroundPackage == null || measuredAt == 0L) return 0L
        val from = maxOf(measuredAt, foregroundSince)
        return (System.currentTimeMillis() - from).coerceAtLeast(0L)
    }

    private inline fun List<Grant>.bonus(pkg: String, dayMatches: (String) -> Boolean): Int =
        filter { it.packageName == pkg && dayMatches(it.dayKey) }.sumOf { it.minutes }

    companion object {
        const val REFRESH_MS = 20_000L

        /** How far before today a website's visits count for its breaks, as an app's do. */
        private const val BREAK_LOOKBACK_MS = 3 * 60 * 60_000L
        const val FORCED_REFRESH_MS = 1_000L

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

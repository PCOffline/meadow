package dev.pcoffline.meadow.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import dev.pcoffline.meadow.data.Breaks

/** Reads the system usage log; the arithmetic lives in [ForegroundTime]. */
class UsageTracker(private val context: Context) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private val recent = RecentEvents(::readEvents)
    private val openAt = OpenAt(::readEvents)

    fun hasPermission(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        // Android 16 made checkOpNoThrow the current call again and deprecated the "unsafe" name.
        val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Milliseconds of foreground time per package inside [start, end), or null when the phone no
     * longer keeps a record that fine (see [dailyTotals]).
     */
    fun usageBetween(start: Long, end: Long): Map<String, Long>? {
        if (!hasPermission() || end <= start) return emptyMap()
        val now = System.currentTimeMillis()
        val clippedEnd = minOf(end, now)
        // Look back a little so an app that was already open at `start` is counted from `start`.
        val from = start - LOOKBACK_MS
        val events = events(from, clippedEnd, now)
        // The log covers the whole stretch when it's recent, or when it reaches back past its start:
        // then a quiet log means nothing was used.
        if (start >= now - LOG_KEPT_MS || events.firstOrNull()?.let { it.time < start } == true) {
            return ForegroundTime.totals(events, start, clippedEnd)
        }
        return dailyTotals(start, clippedEnd) ?: events.takeIf { it.isNotEmpty() }?.let { ForegroundTime.totals(it, start, clippedEnd) }
    }

    private var androidFor = Long.MIN_VALUE
    private var androidReadAt = Long.MIN_VALUE
    private var android: Map<String, Long>? = null

    /** When the first of Android's daily totals in the last [androidToday] starts; null without one. */
    @Volatile var androidFrom: Long? = null
        private set

    /**
     * Each app's time on screen today, from Android's own daily totals ([DailyTotals]), as of [now].
     * It is read at most once each [ANDROID_EVERY_MS]. Null without a total that starts today.
     */
    @Synchronized
    fun androidToday(dayStart: Long, now: Long): Map<String, Long>? {
        if (!hasPermission() || now <= dayStart) return null
        if (androidFor == dayStart && now - androidReadAt in 0 until ANDROID_EVERY_MS) return android
        val lines = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, dayStart, now).orEmpty()
            .map { DailyLine(it.packageName, it.firstTimeStamp, it.lastTimeStamp, onScreen(it)) }
        android = DailyTotals.today(lines, dayStart, now) { until -> usageBetween(dayStart, until).orEmpty() }
        androidFrom = lines.map { it.start }.filter { it in dayStart..now }.minOrNull()
        androidFor = dayStart
        androidReadAt = now
        return android
    }

    /** The time that the app was visible: on screen, also under another window or in picture-in-picture. */
    private fun onScreen(stats: UsageStats): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) maxOf(stats.totalTimeVisible, stats.totalTimeInForeground) else stats.totalTimeInForeground

    /**
     * Milliseconds that each app was visible inside [start, end), also under another window, in
     * split screen and in picture-in-picture ([ForegroundTime.visibleTotals]). For a stretch up
     * to now, such as today or a cap's hours, read with the same events as the day's usage.
     */
    fun visibleBetween(start: Long, end: Long): Map<String, Long> {
        if (!hasPermission() || end <= start) return emptyMap()
        val now = System.currentTimeMillis()
        val clippedEnd = minOf(end, now)
        if (clippedEnd <= start) return emptyMap()
        return ForegroundTime.visibleTotals(events(start - LOOKBACK_MS, clippedEnd, now), start, clippedEnd, STOPS_LOGGED)
    }

    /** Each app's visible stretches from [Breaks.LOOKBACK_MS] before [dayStart] to [end], as [visibleBetween] counts them. */
    fun visibleVisitsAround(dayStart: Long, end: Long): Map<String, List<Visit>> {
        if (!hasPermission() || end <= dayStart) return emptyMap()
        val now = System.currentTimeMillis()
        val clippedEnd = minOf(end, now)
        val from = dayStart - Breaks.LOOKBACK_MS
        return ForegroundTime.visibleVisits(events(from, clippedEnd, now), from, clippedEnd, STOPS_LOGGED)
    }

    /**
     * The events in [from, to). A stretch that ends now, as today so far does, is kept between
     * reads ([RecentEvents]). An app on screen since before [from] has no event after it ([OpenAt]).
     */
    private fun events(from: Long, to: Long, now: Long): List<ScreenEvent> =
        openAt.withOpenApp(from, to, now, recent.between(from, to, now) ?: readEvents(from, to))

    /**
     * Replays events in [from, to) on top of [before] (what was resumed at [from]) and returns
     * what is resumed at [to]. Callers poll with short windows so each check stays cheap.
     */
    fun frontAfter(before: Front, from: Long, to: Long): Front {
        if (!hasPermission() || to <= from) return before
        return ForegroundTime.frontAfter(before, readEvents(from, to))
    }

    /** The usage log's events in [from, to) that a usage report shows ([UsageReport.READ]), as Android gave them. */
    internal fun logEvents(from: Long, to: Long): List<LogEvent> {
        if (!hasPermission() || to <= from) return emptyList()
        val log = usm.queryEvents(from, to) ?: return emptyList()
        val result = ArrayList<LogEvent>()
        val event = UsageEvents.Event()
        while (log.hasNextEvent()) {
            log.getNextEvent(event)
            if (event.eventType in UsageReport.READ) result += LogEvent(event.timeStamp, event.eventType, event.packageName ?: continue, event.className)
        }
        return result
    }

    private fun readEvents(from: Long, to: Long): List<ScreenEvent> {
        val log = usm.queryEvents(from, to) ?: return emptyList()
        val result = ArrayList<ScreenEvent>()
        val event = UsageEvents.Event()
        while (log.hasNextEvent()) {
            log.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val kind = when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> ScreenEvent.Kind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> ScreenEvent.Kind.PAUSED
                EVENT_ACTIVITY_STOPPED -> ScreenEvent.Kind.STOPPED
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN, EVENT_DEVICE_SHUTDOWN ->
                    ScreenEvent.Kind.SCREEN_OFF
                EVENT_DEVICE_STARTUP -> ScreenEvent.Kind.STARTUP
                else -> continue
            }
            result += ScreenEvent(event.timeStamp, kind, pkg, event.className)
        }
        return result
    }

    /**
     * Older days may have aged out of the event log. Android keeps daily totals a while longer,
     * then only weekly, monthly and yearly ones; those would count the other days in them too, so
     * only daily totals inside [start, end) are used, and without any the answer is null.
     */
    private fun dailyTotals(start: Long, end: Long): Map<String, Long>? {
        val days = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end).orEmpty()
            .filter { it.firstTimeStamp >= start - BUCKET_SLACK_MS && it.lastTimeStamp <= end + BUCKET_SLACK_MS }
        if (days.isEmpty()) return null
        val totals = HashMap<String, Long>()
        days.forEach { if (it.totalTimeInForeground > 0) totals[it.packageName] = (totals[it.packageName] ?: 0L) + it.totalTimeInForeground }
        return totals
    }

    private companion object {
        const val LOOKBACK_MS = 3 * 60 * 60_000L

        // Android logs an activity's stop from Android 10; before, a pause ends its visibility.
        val STOPS_LOGGED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        // Android keeps the event log for about a week or more; inside that, it's complete.
        const val LOG_KEPT_MS = 6 * 24 * 60 * 60_000L

        // Daily totals start and end near midnight, not on it.
        const val BUCKET_SLACK_MS = 2 * 60 * 60_000L

        // Android's daily totals are read at most this often.
        const val ANDROID_EVERY_MS = 60_000L

        // Constants added in later API levels; the values are stable.
        const val EVENT_ACTIVITY_STOPPED = 23
        const val EVENT_DEVICE_SHUTDOWN = 26
        const val EVENT_DEVICE_STARTUP = 27
    }
}

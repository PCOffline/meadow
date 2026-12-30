package dev.pcoffline.meadow.enforcement

import java.time.ZonedDateTime
import dev.pcoffline.meadow.data.OpenTime
import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.data.Emergency
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.LocalStore
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.SiteClock
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.WeekRule
import dev.pcoffline.meadow.usage.AppCatalog
import dev.pcoffline.meadow.usage.UsageHistory
import dev.pcoffline.meadow.usage.UsageTracker
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder
import java.io.File
import java.time.DayOfWeek
import java.time.temporal.ChronoUnit

/** How the engine works out each app's budget: the week so far, extra time, unlocks, hours and caps. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class EngineBudgetsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val today = Days.today()
    private lateinit var store: LocalStore
    private lateinit var engine: LimitEngine

    @Before
    fun setUp() {
        listOf("meadow_store", "meadow_sites").forEach { app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        File(app.filesDir, UsageHistory.FILE).delete()
        File(app.filesDir, UsageHistory.COUNTED_FILE).delete()
        store = LocalStore(app)
    }

    private fun engine(): LimitEngine {
        val catalog = AppCatalog(app)
        val tracker = UsageTracker(app)
        return LimitEngine(store, tracker, UsageHistory(app, tracker, catalog), catalog, SiteClock(app)).also { engine = it }
    }

    /** [minutes] of [APP] on each day of this week before today, as the phone kept them. */
    private fun earlierThisWeek(minutes: Long) {
        val start = store.weekRule.value.limitStart(today)
        val days = (0 until ChronoUnit.DAYS.between(start, today)).associate { Days.key(start.plusDays(it)) to mapOf(APP to minutes * 60_000L) }
        File(app.filesDir, UsageHistory.FILE).writeText(Json.encodeToString(days))
    }

    /** Android's own total for today: [minutes] of [pkg] visible since midnight. */
    private fun androidToday(pkg: String, minutes: Long) {
        val stats: UsageStats = UsageStatsBuilder.newBuilder().setPackageName(pkg).setFirstTimeStamp(Days.startMillis(today))
            .setLastTimeStamp(System.currentTimeMillis()).build()
        UsageStats::class.java.getField("mTotalTimeVisible").setLong(stats, minutes * 60_000L)
        shadowOf(app.getSystemService(UsageStatsManager::class.java)).addUsageStats(UsageStatsManager.INTERVAL_DAILY, stats)
    }

    @Test
    fun `a limited app's time today is the larger of the log's count and Android's own total (#243)`() {
        androidToday(APP, 40)
        androidToday("com.other", 50)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 300)))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertEquals(40 * 60_000L, budget.usedTodayMs)
        assertEquals(40 * 60_000L, budget.usedWeekMs)
        assertTrue(budget.exhausted)
        // The garden and the app list show the same time. An app without a limit keeps the log's count.
        assertEquals(40 * 60_000L, engine.todayUsage()[APP])
        assertNull(engine.todayUsage()["com.other"])
        // The week's limits and Stats count the same time later.
        assertEquals(40 * 60_000L, UsageHistory(app, UsageTracker(app), AppCatalog(app)).day(today)!![APP])
    }

    @Test
    fun `a limited app counts while it is visible under another app's window, also for its caps (#243)`() {
        val now = System.currentTimeMillis()
        assumeTrue("the events are today's", now - Days.startMillis(today) > 5 * 60_000L)
        val usm = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        usm.addEvent(APP, now - 120_000, UsageEvents.Event.ACTIVITY_RESUMED)
        // Game Booster opens over it: the app pauses, but stays on screen.
        usm.addEvent("com.samsung.android.game.gos", now - 100_000, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent(APP, now - 100_000, UsageEvents.Event.ACTIVITY_PAUSED)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 0, caps = listOf(TimeCap((1..7).toList(), 0, 1440, 10)))))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertTrue("${budget.usedTodayMs}", budget.usedTodayMs in 120_000L..130_000L)
        assertTrue("${budget.capRemainingMs}", budget.capRemainingMs!! in (10 * 60_000L - 130_000L)..(10 * 60_000L - 120_000L))
        // In front, it had only 20 seconds; the overlay keeps its own time in front.
        assertTrue("${engine.todayUsage()}", engine.todayUsage()["com.samsung.android.game.gos"]!! in 100_000L..110_000L)
    }

    @Test
    fun `a limited app's time outside its hours comes from the log, which knows when it was used (#243)`() {
        androidToday(APP, 40)
        val never = Schedule((1..7).associateWith { emptyList<TimeWindow>() })
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 60, 0, schedule = never)))
        store.setGrants(listOf(Grant("g1", APP, 20, Days.todayKey())))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertEquals(40 * 60_000L, budget.usedTodayMs)
        assertEquals(20 * 60_000L, budget.outsideHoursAllowanceMs)
    }

    private val daysSoFar get() = ChronoUnit.DAYS.between(store.weekRule.value.limitStart(today), today)

    @Test
    fun `the week so far comes from the days the phone kept, and its extra time from this week's grants`() {
        earlierThisWeek(20)
        val lastWeek = Days.key(store.weekRule.value.limitStart(today).minusDays(1))
        store.setGrants(
            listOf(
                Grant("g1", APP, 15, Days.todayKey()),
                Grant("g2", APP, 10, lastWeek),
                Grant("g3", APP, 5, "not a day"),
                Grant("g4", "com.other", 30, Days.todayKey()),
            ),
        )
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 300)))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertEquals(daysSoFar * 20 * 60_000L, budget.usedWeekMs)
        assertEquals(15, budget.bonusTodayMinutes)
        assertEquals(15, budget.bonusWeekMinutes)
        // Measured once a day: a second look reads the same.
        assertEquals(budget.usedWeekMs, engine.budget(APP)!!.usedWeekMs)
    }

    @Test
    fun `a Bumblebee's yes to more time this week ends a weekly rest (#254)`() {
        // A week that started before today, so the days before today can use it up.
        store.setWeekStart(DayOfWeek.entries.first { it in WeekRule.CHOICES && it != today.dayOfWeek })
        earlierThisWeek(20)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, (daysSoFar * 20).toInt())))
        assertTrue(engine().budget(APP, forceRefresh = true)!!.exhausted)
        store.setGrants(listOf(Grant("g1", APP, 15, Days.todayKey(), System.currentTimeMillis(), listOf(RestReason.WEEK))))
        val budget = engine.budget(APP)!!
        assertFalse(budget.exhausted)
        assertEquals(15 * 60_000L, budget.remainingMs)
    }

    @Test
    fun `each reason's grant raises only its own limit, and one without a reason raises each (#254)`() {
        store.setWeekStart(DayOfWeek.entries.first { it in WeekRule.CHOICES && it != today.dayOfWeek })
        val never = Schedule((1..7).associateWith { emptyList<TimeWindow>() })
        val allDay = (1..7).toList()
        val caps = listOf(TimeCap(allDay, 0, 1440, 10))
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 300, schedule = never, caps = caps)))
        val yesterday = Days.key(today.minusDays(1))
        fun with(vararg grants: Grant): AppBudget {
            store.setGrants(grants.toList())
            return engine().budget(APP, forceRefresh = true)!!
        }
        fun grant(minutes: Int, vararg reasons: RestReason, day: String = Days.todayKey(), cap: Pair<Int, Int>? = null) =
            Grant("g$minutes", APP, minutes, day, 0L, reasons.toList(), cap?.first, cap?.second)

        // Today's, this week's, outside the hours, the cap's, and given today.
        fun AppBudget.row() = listOf(bonusTodayMinutes.toLong(), bonusWeekMinutes.toLong(), outsideHoursAllowanceMs, capRemainingMs, grantedTodayMinutes.toLong())
        val m = 60_000L
        assertEquals(listOf(15L, 0L, 0L, 10 * m, 15L), with(grant(15, RestReason.DAY)).row())
        // A week grant from an earlier day of this week still counts.
        assertEquals(listOf(0L, 15L, 0L, 10 * m, 0L), with(grant(15, RestReason.WEEK, day = yesterday)).row())
        val hours = with(grant(15, RestReason.HOURS))
        assertEquals(listOf(0L, 0L, 15 * m, 10 * m, 15L), hours.row())
        // Open outside the hours, but its 10m cap still applies.
        assertEquals(10 * m, hours.remainingMs)
        // A cap grant raises only the cap with its hours.
        assertEquals(listOf(0L, 0L, 0L, 25 * m, 20L), with(grant(15, RestReason.CAP, cap = 0 to 1440), grant(5, RestReason.CAP, cap = 600 to 900)).row())
        assertEquals(listOf(15L, 15L, 0L, 10 * m, 15L), with(grant(15, RestReason.WEEK, RestReason.DAY)).row())
        // Yesterday's day grant is over.
        assertEquals(listOf(0L, 0L, 0L, 10 * m, 0L), with(grant(15, RestReason.DAY, day = yesterday)).row())
        // A grant from before reasons raises each limit.
        assertEquals(listOf(15L, 15L, 15 * m, 25 * m, 15L), with(Grant("g1", APP, 15, Days.todayKey())).row())
    }

    @Test
    fun `only a grant for a break, or one without a reason, can end a break (#254)`() {
        val grants = listOf(
            Grant("old", APP, 5, Days.todayKey(), 1_000L),
            Grant("break", APP, 10, Days.todayKey(), 2_000L, listOf(RestReason.BREAK)),
            Grant("day", APP, 15, Days.todayKey(), 3_000L, listOf(RestReason.DAY)),
            Grant("both", APP, 20, Days.todayKey(), 4_000L, listOf(RestReason.DAY, RestReason.BREAK)),
            Grant("unstored", APP, 25, Days.todayKey(), 0L, listOf(RestReason.BREAK)),
            Grant("other", "com.other", 30, Days.todayKey(), 5_000L, listOf(RestReason.BREAK)),
        )
        assertEquals(listOf(1_000L to 5 * 60_000L, 2_000L to 10 * 60_000L, 4_000L to 20 * 60_000L), LimitEngine.breakGrants(grants, APP))
    }

    @Test
    fun `a budget knows when today and the week of weekly limits end`() {
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 300)))
        val budget = engine().budget(APP, forceRefresh = true)!!
        val now = System.currentTimeMillis()
        assertTrue(budget.untilDayEndsMs!! in 1..24 * 3600_000L)
        val nextWeek = Days.startMillis(store.weekRule.value.limitStart(today).plusWeeks(1))
        assertTrue(kotlin.math.abs(nextWeek - now - budget.untilWeekEndsMs!!) < 5_000L)
    }

    @Test
    fun `an emergency unlock for another app doesn't open this one`() {
        store.setEmergency(Emergency(System.currentTimeMillis() + 60_000L, "com.other"))
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 0)))
        assertEquals(0L, engine().budget(APP)!!.emergencyUntilMillis)
        store.setEmergency(Emergency(System.currentTimeMillis() + 60_000L, null))
        assertTrue(engine.budget(APP)!!.emergency)
    }

    @Test
    fun `extra time on an app with hours can also be spent outside them`() {
        val never = Schedule((1..7).associateWith { emptyList<TimeWindow>() })
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 0, schedule = never)))
        store.setGrants(listOf(Grant("g1", APP, 20, Days.todayKey())))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertTrue(budget.outsideHours)
        assertEquals(20 * 60_000L, budget.outsideHoursAllowanceMs)
        assertEquals(20 * 60_000L, budget.remainingMs)
    }

    @Test
    fun `extra time asked before midnight and answered after it counts today, for hours and for a cap`() {
        val yesterday = Days.key(today.minusDays(1))
        val never = Schedule((1..7).associateWith { emptyList<TimeWindow>() })
        val cap = TimeCap((1..7).toList(), 0, 1440, 10)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 0, schedule = never), AppLimit("com.other", "Other", 0, 0, caps = listOf(cap))))
        val answered = System.currentTimeMillis()
        store.setGrants(
            listOf(
                Grant("g1", APP, 20, yesterday, atMillis = answered, reasons = listOf(RestReason.HOURS)),
                Grant("g2", "com.other", 5, yesterday, atMillis = answered, reasons = listOf(RestReason.CAP), capFrom = 0, capTo = 1440),
                // Answered yesterday too: it is over.
                Grant("g3", APP, 40, yesterday, atMillis = Days.startMillis(today) - 60_000, reasons = listOf(RestReason.HOURS)),
                Grant("g4", "com.other", 40, yesterday, atMillis = Days.startMillis(today) - 60_000, reasons = listOf(RestReason.CAP), capFrom = 0, capTo = 1440),
            ),
        )
        val (hours, capped) = engine().budgets(forceRefresh = true)
        assertEquals(20 * 60_000L, hours.outsideHoursAllowanceMs)
        assertEquals(15 * 60_000L, capped.capRemainingMs)
    }

    @Test
    fun `the week so far is read again once usage access is on`() {
        val yesterday = today.minusDays(1)
        store.setWeekStart(yesterday.dayOfWeek)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 300)))
        val pm = shadowOf(app.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = APP; applicationInfo = ApplicationInfo().apply { packageName = APP } })
        val main = ComponentName(APP, "$APP.Main")
        pm.addActivityIfNotPresent(main)
        pm.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        val noon = Days.startMillis(yesterday) + 12 * 60 * 60_000L
        val usm = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        usm.addEvent(APP, noon, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent(APP, noon + 10 * 60_000L, UsageEvents.Event.ACTIVITY_PAUSED)
        val access = shadowOf(app.getSystemService(AppOpsManager::class.java))
        access.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)
        assertEquals(0L, engine().budget(APP, forceRefresh = true)!!.usedWeekMs)

        access.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        assertEquals(10 * 60_000L, engine.budget(APP, forceRefresh = true)!!.usedWeekMs)
    }

    @Test
    fun `a cap on now counts its own minutes, and a cap on other days doesn't`() {
        val now = (1..7).toList()
        store.setLimits(
            listOf(
                AppLimit(APP, "Pebbles", 60, 0, caps = listOf(TimeCap(now, 0, 1440, 10))),
                AppLimit("com.other", "Other", 60, 0, caps = listOf(TimeCap(listOf(if (today.dayOfWeek == DayOfWeek.MONDAY) 2 else 1), 0, 1440, 10))),
            ),
        )
        val (capped, other) = engine().budgets(forceRefresh = true)
        assertEquals(10 * 60_000L, capped.capRemainingMs)
        assertEquals(10 * 60_000L, capped.remainingMs)
        assertNull(other.capRemainingMs)
    }

    @Test
    fun `of two used-up caps, the one that ends last says when, and an ask is for each`() {
        val now = System.currentTimeMillis()
        assumeTrue("the events are today's", now - Days.startMillis(today) > 5 * 60_000L)
        val usm = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        usm.addEvent(APP, now - 200_000, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent(APP, now - 20_000, UsageEvents.Event.ACTIVITY_PAUSED)
        usm.addEvent(APP, now - 20_000, UsageEvents.Event.ACTIVITY_STOPPED)
        val all = (1..7).toList()
        // The first is over by more, and ends a minute earlier.
        val caps = listOf(TimeCap(all, 0, 1439, 1), TimeCap(all, 0, 1440, 2))
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 60, 0, caps = caps)))
        val both = engine().budget(APP, forceRefresh = true)!!
        assertTrue(both.restingByCap)
        assertEquals(both.untilDayEndsMs, both.wakesInMs)
        assertNull(both.cap)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 60, 0, caps = caps.drop(1))))
        assertEquals(caps[1], engine.budget(APP)!!.cap)
    }

    @Test
    fun `an app with today's time used knows that tomorrow has no hours`() {
        androidToday(APP, 40)
        val closedTomorrow = Schedule(mapOf(today.plusDays(1).dayOfWeek.value to emptyList()))
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 0, schedule = closedTomorrow)))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertTrue(budget.opensAfterTomorrow)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 0, schedule = Schedule())))
        assertFalse(engine.budget(APP)!!.opensAfterTomorrow)
    }

    @Test
    fun `the phone and the home screen are never limited, whatever is stored`() {
        store.setLimits(listOf(AppLimit("com.android.systemui", "System", 5, 0), AppLimit(app.packageName, "Meadow", 5, 0)))
        assertNull(engine().limitFor("com.android.systemui"))
        assertNull(engine.budget(app.packageName))
        assertTrue(engine.budgets().isEmpty())
    }

    @Test
    fun `the app in front counts its time since the last measure`() {
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 0)))
        engine().todayUsage(forceRefresh = true)
        engine.setForeground(APP)
        Thread.sleep(50)
        assertTrue((engine.todayUsage()[APP] ?: 0L) > 0L)
        assertTrue(engine.budget(APP)!!.usedTodayMs > 0L)
        engine.setForeground(APP)
        engine.setForeground(null)
        assertEquals(null, engine.todayUsage()[APP])
    }

    @Test
    fun `the app in front inside its hours spends its extra time and its cap with the time since the last measure`() {
        val allDay = Schedule.everyDay(TimeWindow.ALL_DAY)
        val edges = Schedule.everyDay(TimeWindow(0, 1), TimeWindow(1439, 1440))
        store.setLimits(
            listOf(
                AppLimit(APP, "Pebbles", 30, 0, schedule = allDay, caps = listOf(TimeCap((1..7).toList(), 0, 1440, 10))),
                AppLimit("com.other", "Other", 30, 0, schedule = edges),
            ),
        )
        store.setGrants(listOf(Grant("g1", APP, 20, Days.todayKey()), Grant("g2", "com.other", 5, Days.todayKey())))
        engine().todayUsage(forceRefresh = true)
        engine.setForeground(APP)
        Thread.sleep(50)
        val (pebbles, other) = engine.budgets()
        assertEquals(false, pebbles.outsideHours)
        val cap = pebbles.capRemainingMs!!
        assertTrue(cap in 1 until 30 * 60_000L)
        assertEquals(20 * 60_000L, pebbles.outsideHoursAllowanceMs)
        // The other app wasn't used, so it has all of its extra time to spend.
        assertEquals(5 * 60_000L, other.outsideHoursAllowanceMs)
    }

    private companion object {
        const val APP = "com.example.pebbles"
    }

    @Test
    fun `an app in front with breaks counts its use in a row, and extra time granted during a break opens it (#215)`() {
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 0, breaks = Breaks(30, 60))))
        engine().todayUsage(forceRefresh = true)
        engine.setForeground(APP)
        Thread.sleep(50)
        val using = engine.budget(APP)!!
        assertTrue("a use under way: ${using.breakLeftMs}", using.breakLeftMs!! in 1 until 30 * 60_000L)
        assertTrue(using.useStartedAt > 0L)
        // A grant without its time isn't counted for breaks.
        store.setGrants(listOf(Grant("g1", APP, 10, Days.todayKey())))
        assertTrue(engine.budget(APP)!!.breakLeftMs!! < 30 * 60_000L)
        engine.setForeground(null)
    }

    /** A time approved ahead that started [ago] minutes ago (or starts later, when negative), for [minutes]. */
    private fun opened(ago: Long, minutes: Int, total: Int? = null, breaks: Breaks? = null): Grant {
        val start = ZonedDateTime.now().minusMinutes(ago)
        val day = Days.key(start.toLocalDate())
        return Grant("o$ago", APP, 0, day, atMillis = 1L, open = OpenTime(day, start.hour * 60 + start.minute, minutes, total, breaks))
    }

    /** [APP] on screen from [seconds] ago until now, as the log says. */
    private fun onScreenFor(seconds: Long) = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        .addEvent(APP, System.currentTimeMillis() - seconds * 1000, UsageEvents.Event.ACTIVITY_RESUMED)

    private val neverOpen = Schedule((1..7).associateWith { emptyList<TimeWindow>() })

    @Test
    fun `a time approved ahead opens the app over every limit, cap and break, until it ends`() {
        androidToday(APP, 40)
        val cap = TimeCap((1..7).toList(), 0, 1440, 10)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 30, 30, schedule = neverOpen, caps = listOf(cap), breaks = Breaks(1, 60))))
        assertTrue(engine().budget(APP, forceRefresh = true)!!.exhausted)
        store.setGrants(listOf(opened(ago = 30, minutes = 90), opened(ago = -120, minutes = 60)))
        val open = engine.budget(APP)!!
        assertFalse(open.exhausted)
        assertTrue("${open.remainingMs}", open.remainingMs in 59 * 60_000L..60 * 60_000L)
        assertFalse(open.open!!.staysOpen)
        assertEquals(40 * 60_000L, open.usedTodayMs)
        assertEquals(store.grants.value[1].open, open.opensLater)

        // Ended, or not started: the limit holds.
        store.setGrants(listOf(opened(ago = 90, minutes = 60), opened(ago = -5, minutes = 60)))
        assertTrue(engine.budget(APP)!!.exhausted)
        assertNull(engine.budget(APP)!!.open)
    }

    @Test
    fun `when its own total is used up, the limit holds again`() {
        onScreenFor(seconds = 150)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 0, schedule = neverOpen)))
        store.setGrants(listOf(opened(ago = 30, minutes = 90, total = 5)))
        val left = engine().budget(APP, forceRefresh = true)!!.open!!.totalLeftMs!!
        assertTrue("$left", left in 140_000L..150_000L)
        store.setGrants(listOf(opened(ago = 30, minutes = 90, total = 2)))
        val spent = engine.budget(APP)!!
        assertNull(spent.open)
        assertTrue(spent.exhausted)
    }

    @Test
    fun `its own breaks count use from its start`() {
        onScreenFor(seconds = 150)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 0, schedule = neverOpen)))
        store.setGrants(listOf(opened(ago = 30, minutes = 90, breaks = Breaks(2, 15))))
        assertTrue(engine().budget(APP, forceRefresh = true)!!.restingByBreak)
        // Started this minute: the use before it doesn't count.
        store.setGrants(listOf(opened(ago = 0, minutes = 90, breaks = Breaks(2, 15))))
        assertFalse(engine.budget(APP)!!.exhausted)
    }

    @Test
    fun `a break that outlasts a time approved ahead opens the app when its own limit does`() {
        onScreenFor(seconds = 150)
        val hour = Breaks(2, 60)
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 0, schedule = neverOpen)))
        store.setGrants(listOf(opened(ago = 30, minutes = 35, breaks = hour)))
        val past = engine().budget(APP, forceRefresh = true)!!
        assertTrue(past.restingByBreak)
        assertNull("its hours never open", past.wakesInMs)

        // The time approved ahead is still on when the break ends.
        store.setGrants(listOf(opened(ago = 30, minutes = 120, breaks = hour)))
        assertEquals(0L, engine.budget(APP)!!.closedAfterRestMs)

        // Nothing of its own rests the app then.
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 300, 0)))
        store.setGrants(listOf(opened(ago = 30, minutes = 35, breaks = hour)))
        assertEquals(0L, engine.budget(APP)!!.closedAfterRestMs)
    }

    @Test
    fun `a time approved ahead is when a resting app opens, when it comes first`() {
        store.setLimits(listOf(AppLimit(APP, "Pebbles", 0, 0, schedule = neverOpen)))
        store.setGrants(listOf(opened(ago = -240, minutes = 60), opened(ago = -120, minutes = 60)))
        val budget = engine().budget(APP, forceRefresh = true)!!
        assertTrue(budget.exhausted)
        assertTrue(budget.approvedFirst)
        assertTrue("${budget.wakesInMs}", budget.wakesInMs!! in 118 * 60_000L..120 * 60_000L)
    }
}

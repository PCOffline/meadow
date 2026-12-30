package dev.pcoffline.meadow.usage

import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Days
import dev.pcoffline.meadow.enforcement.BreakClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder

/**
 * Days older than the event log come from Android's daily totals or not at all: its weekly and
 * monthly totals cover other days too, and once counted one day as a week of use.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UsageTrackerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val usm = shadowOf(context.getSystemService(UsageStatsManager::class.java))
    private val tracker = UsageTracker(context)
    private val hour = 60 * 60_000L

    private val old = Days.today().minusDays(20)
    private val start = Days.startMillis(old)
    private val end = Days.endMillis(old)

    private fun bucket(interval: Int, from: Long, to: Long, ms: Long) = usm.addUsageStats(
        interval,
        UsageStatsBuilder.newBuilder().setPackageName("com.example.feed").setFirstTimeStamp(from).setLastTimeStamp(to).setTotalTimeInForeground(ms).build(),
    )

    @Test
    fun `an old day with only weekly totals has no record`() {
        bucket(UsageStatsManager.INTERVAL_WEEKLY, start - 3 * 24 * hour, start + 4 * 24 * hour, 40 * hour)
        assertNull(tracker.usageBetween(start, end))
    }

    @Test
    fun `an old day uses its own daily total, not the week around it`() {
        bucket(UsageStatsManager.INTERVAL_WEEKLY, start - 3 * 24 * hour, start + 4 * 24 * hour, 40 * hour)
        bucket(UsageStatsManager.INTERVAL_DAILY, start - 24 * hour, start, 5 * hour)
        bucket(UsageStatsManager.INTERVAL_DAILY, start, end, 2 * hour)
        assertEquals(mapOf("com.example.feed" to 2 * hour), tracker.usageBetween(start, end))
    }

    @Test
    fun `an old day the event log still reaches is counted from the log`() {
        usm.addEvent("com.example.feed", start - hour, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("com.example.feed", start + hour, UsageEvents.Event.ACTIVITY_PAUSED)
        bucket(UsageStatsManager.INTERVAL_WEEKLY, start - 3 * 24 * hour, start + 4 * 24 * hour, 40 * hour)
        assertEquals(mapOf("com.example.feed" to hour), tracker.usageBetween(start, end))
    }

    @Test
    fun `an app on screen since long before the stretch is counted from its start`() {
        // #159: opened in the evening and still on screen an hour after midnight.
        val stretchStart = System.currentTimeMillis() - hour
        usm.addEvent("com.example.feed", stretchStart - 4 * hour, UsageEvents.Event.ACTIVITY_RESUMED)
        assertEquals(mapOf("com.example.feed" to hour), tracker.usageBetween(stretchStart, stretchStart + hour))
    }

    @Test
    fun `the visits around a day reach back past the longest use and break before it`() {
        // Used from 4 to 3.5 hours before midnight, then a break of 8 hours: it goes on past midnight.
        val now = System.currentTimeMillis()
        val dayStart = now - hour
        usm.addEvent("com.example.feed", dayStart - 4 * hour, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("com.example.feed", dayStart - 4 * hour + hour / 2, UsageEvents.Event.ACTIVITY_PAUSED)
        usm.addEvent("com.example.feed", dayStart - 4 * hour + hour / 2, UsageEvents.Event.ACTIVITY_STOPPED)
        val visits = tracker.visibleVisitsAround(dayStart, now)["com.example.feed"].orEmpty()
        assertEquals(hour / 2, visits.sumOf { it.end - it.start })
        val state = BreakClock.state(Breaks(30, 480), visits, emptyList(), now)
        assertEquals(dayStart - 4 * hour + hour / 2 + 8 * hour, state.breakUntil)
    }

    @Test
    fun `a recent quiet day is known to be quiet`() {
        val recent = Days.today().minusDays(2)
        bucket(UsageStatsManager.INTERVAL_WEEKLY, Days.startMillis(recent) - 24 * hour, Days.endMillis(recent), 40 * hour)
        assertEquals(emptyMap<String, Long>(), tracker.usageBetween(Days.startMillis(recent), Days.endMillis(recent)))
    }

    @Test
    fun `without usage access, or for a stretch that ends before it starts, nothing is used`() {
        usm.addEvent("com.example.feed", start + hour, UsageEvents.Event.ACTIVITY_RESUMED)
        assertEquals(emptyMap<String, Long>(), tracker.usageBetween(end, start))
        assertEquals("com.example.notes", tracker.frontAfter(Front.of("com.example.notes"), end, start).app)
        shadowOf(context.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        assertFalse(tracker.hasPermission())
        assertEquals(emptyMap<String, Long>(), tracker.usageBetween(start, end))
        assertEquals("com.example.notes", tracker.frontAfter(Front.of("com.example.notes"), start, end).app)
    }

    @Test
    fun `the app in front follows the log, and the screen going off leaves nothing in front`() {
        val now = System.currentTimeMillis()
        usm.addEvent("com.example.feed", now - 50_000, UsageEvents.Event.ACTIVITY_RESUMED)
        // Events Meadow doesn't read are passed over.
        usm.addEvent("com.example.feed", now - 45_000, UsageEvents.Event.CONFIGURATION_CHANGE)
        assertEquals("com.example.feed", tracker.frontAfter(Front.NONE, now - 60_000, now).app)
        usm.addEvent("com.example.feed", now - 40_000, UsageEvents.Event.SCREEN_NON_INTERACTIVE)
        assertEquals(null, tracker.frontAfter(Front.of("com.example.feed"), now - 45_000, now).app)
    }

    @Test
    fun `a recent stretch counts each way the screen ends`() {
        val now = System.currentTimeMillis()
        val from = now - 10 * 60_000
        usm.addEvent("com.example.feed", from + 60_000, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("com.example.feed", from + 2 * 60_000, UsageEvents.Event.KEYGUARD_SHOWN)
        usm.addEvent("com.example.chat", from + 3 * 60_000, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("com.example.chat", from + 4 * 60_000, 23) // Activity stopped.
        usm.addEvent("com.example.maps", from + 5 * 60_000, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("android", from + 6 * 60_000, 26) // Device shut down.
        usm.addEvent("android", from + 7 * 60_000, 27) // Device started.
        assertEquals(
            mapOf("com.example.feed" to 60_000L, "com.example.chat" to 60_000L, "com.example.maps" to 60_000L),
            tracker.usageBetween(from, now),
        )
    }

    @Test
    fun `an old day with its own daily total of nothing was quiet`() {
        bucket(UsageStatsManager.INTERVAL_DAILY, start, end, 0)
        assertEquals(emptyMap<String, Long>(), tracker.usageBetween(start, end))
    }

    @Test
    fun `an old day the log reaches only part of is counted from what it has`() {
        usm.addEvent("com.example.feed", start + hour, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("com.example.feed", start + 2 * hour, UsageEvents.Event.ACTIVITY_PAUSED)
        assertEquals(mapOf("com.example.feed" to hour), tracker.usageBetween(start, end))
    }

    /** Today's daily total for [pkg] from [from], with [visibleMs] visible and [frontMs] in front. */
    private fun todayTotal(pkg: String, from: Long, visibleMs: Long, frontMs: Long) {
        val stats: UsageStats = UsageStatsBuilder.newBuilder().setPackageName(pkg).setFirstTimeStamp(from)
            .setLastTimeStamp(System.currentTimeMillis()).setTotalTimeInForeground(frontMs).build()
        // The builder can't set the visible time: Android keeps it in a field of its own.
        UsageStats::class.java.getField("mTotalTimeVisible").setLong(stats, visibleMs)
        usm.addUsageStats(UsageStatsManager.INTERVAL_DAILY, stats)
    }

    @Test
    fun `Android's total for today counts the time an app was visible, also under another window (#243)`() {
        val dayStart = Days.startMillis(Days.today())
        val now = System.currentTimeMillis()
        todayTotal("com.example.game", dayStart, visibleMs = 30 * 60_000L, frontMs = 5 * 60_000L)
        todayTotal("com.example.feed", dayStart, visibleMs = 0L, frontMs = 60_000L)
        assertEquals(
            mapOf("com.example.game" to 30 * 60_000L, "com.example.feed" to 60_000L),
            tracker.androidToday(dayStart, now),
        )
    }

    @Test
    fun `Android's total that started yesterday isn't used for today, and the total is read at most once a minute`() {
        val dayStart = Days.startMillis(Days.today())
        val now = System.currentTimeMillis()
        todayTotal("com.example.game", dayStart - hour, visibleMs = 2 * hour, frontMs = 2 * hour)
        assertNull(tracker.androidToday(dayStart, now))
        todayTotal("com.example.game", dayStart, visibleMs = hour, frontMs = hour)
        // Read a moment ago: the same answer, without a new read.
        assertNull(tracker.androidToday(dayStart, now + 30_000L))
        assertEquals(mapOf("com.example.game" to hour), tracker.androidToday(dayStart, now + 60_000L))
    }

    @Test
    fun `without usage access Android's total for today is unknown`() {
        val dayStart = Days.startMillis(Days.today())
        todayTotal("com.example.game", dayStart, visibleMs = hour, frontMs = hour)
        shadowOf(context.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        assertNull(tracker.androidToday(dayStart, System.currentTimeMillis()))
    }

    @Test
    fun `a usage report reads the log's events as Android gave them, and when Android's total starts (#243)`() {
        val now = System.currentTimeMillis()
        val dayStart = Days.startMillis(Days.today())
        usm.addEvent("com.example.game", now - 50_000, UsageEvents.Event.ACTIVITY_RESUMED)
        usm.addEvent("com.example.game", now - 45_000, UsageEvents.Event.CONFIGURATION_CHANGE)
        usm.addEvent("com.example.game", now - 40_000, 23) // Activity stopped.
        usm.addEvent("android", now - 30_000, UsageEvents.Event.KEYGUARD_SHOWN)
        assertEquals(
            listOf(UsageReport.RESUMED, UsageReport.STOPPED, UsageReport.KEYGUARD_SHOWN),
            tracker.logEvents(now - 60_000, now).map { it.type },
        )
        todayTotal("com.example.game", dayStart, visibleMs = hour, frontMs = hour)
        tracker.androidToday(dayStart, now)
        assertEquals(dayStart, tracker.androidFrom)
    }
}

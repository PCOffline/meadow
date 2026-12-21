package dev.pcoffline.meadow.usage

import dev.pcoffline.meadow.usage.ScreenEvent.Kind.PAUSED
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.RESUMED
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.SCREEN_OFF
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.STARTUP
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.STOPPED
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen time from usage logs that no person would plan: pauses with no resume, resumes twice,
 * screens of one app in any order, the screen going off and the phone starting at any moment.
 * Each rule here holds for every log, so each test replays many random ones. A failure names its
 * log's number, which makes the same log again.
 */
class ForegroundTimeRandomLogTest {
    private val apps = listOf("a", "b", "c", "d")
    private val screens = listOf(null, "Main", "Detail")

    /** A log of [length] events at rising times, from [seed]. */
    private fun log(seed: Long, length: Int = 60): List<ScreenEvent> {
        val random = Random(seed)
        var time = 0L
        return List(length) {
            // Often the same millisecond as the last event, as Android writes them.
            time += if (random.nextInt(4) == 0) 0 else 1 + random.nextInt(5_000).toLong()
            when (random.nextInt(10)) {
                in 0..4 -> ScreenEvent(time, RESUMED, apps[random.nextInt(apps.size)], screens[random.nextInt(screens.size)])
                in 5..6 -> ScreenEvent(time, PAUSED, apps[random.nextInt(apps.size)], screens[random.nextInt(screens.size)])
                7 -> ScreenEvent(time, STOPPED, apps[random.nextInt(apps.size)], screens[random.nextInt(screens.size)])
                8 -> ScreenEvent(time, SCREEN_OFF, "android")
                else -> ScreenEvent(time, STARTUP, "android")
            }
        }
    }

    private fun everyLog(check: (seed: Long, events: List<ScreenEvent>, end: Long) -> Unit) {
        for (seed in 1L..LOGS) {
            val events = log(seed)
            check(seed, events, events.last().time + 10_000)
        }
    }

    @Test
    fun `no app has more time than the stretch, and all of them together have no more`() = everyLog { seed, events, end ->
        val totals = ForegroundTime.totals(events, 0, end)
        assertTrue("log $seed: $totals", totals.values.all { it > 0 })
        assertTrue("log $seed: ${totals.values.sum()} of $end", totals.values.sum() <= end)
    }

    @Test
    fun `two stretches side by side have the time of the whole`() = everyLog { seed, events, end ->
        val random = Random(seed)
        val cut = (random.nextDouble() * end).toLong()
        val whole = ForegroundTime.totals(events, 0, end)
        val parts = ForegroundTime.totals(events, 0, cut).toMutableMap()
        ForegroundTime.totals(events, cut, end).forEach { (app, ms) -> parts[app] = (parts[app] ?: 0L) + ms }
        assertEquals("log $seed, cut at $cut", whole, parts)
    }

    @Test
    fun `the app in front after a log is the one whose time goes on`() = everyLog { seed, events, end ->
        val last = events.last().time
        val inFront = ForegroundTime.foregroundAfter(null, events)
        val after = ForegroundTime.totals(events, last, end)
        assertEquals("log $seed", inFront?.let { mapOf(it to end - last) } ?: emptyMap<String, Long>(), after)
    }

    @Test
    fun `a log read in two parts leaves the same apps resumed`() = everyLog { seed, events, _ ->
        // The watcher reads the log a little at a time, by time, and keeps what is resumed between reads.
        val times = events.map { it.time }.distinct()
        val cut = times[Random(seed).nextInt(times.size)]
        val firstPart = ForegroundTime.frontAfter(Front.NONE, events.filter { it.time < cut })
        val inParts = ForegroundTime.frontAfter(firstPart, events.filter { it.time >= cut })
        assertEquals("log $seed, cut at $cut", ForegroundTime.frontAfter(Front.NONE, events), inParts)
    }

    @Test
    fun `time is never counted twice`() = everyLog { seed, events, end ->
        val visits = ForegroundTime.visits(events, 0, end).values.flatten().sortedBy { it.start }
        visits.zipWithNext().forEach { (a, b) -> assertTrue("log $seed: $a and $b", a.end <= b.start) }
    }

    @Test
    fun `nothing counts from the screen going off until an app resumes`() = everyLog { seed, events, end ->
        val visits = ForegroundTime.visits(events, 0, end).values.flatten()
        for (off in events.filter { it.kind == SCREEN_OFF || it.kind == STARTUP }) {
            // A resume of the same millisecond is written before it, so it ends too.
            val resumed = events.firstOrNull { it.kind == RESUMED && it.time > off.time }?.time ?: end
            visits.forEach { assertTrue("log $seed: $it in ${off.time} to $resumed", it.end <= off.time || it.start >= resumed) }
        }
    }

    @Test
    fun `an event that the phone reports twice counts once`() = everyLog { seed, events, end ->
        val twice = events.flatMap { listOf(it, it) }
        assertEquals("log $seed", ForegroundTime.totals(events, 0, end), ForegroundTime.totals(twice, 0, end))
        assertEquals("log $seed", ForegroundTime.foregroundAfter(null, events), ForegroundTime.foregroundAfter(null, twice))
    }

    @Test
    fun `the same log later in the day has the same time`() = everyLog { seed, events, end ->
        val later = 1_794_300_000_000L
        val moved = events.map { it.copy(time = it.time + later) }
        assertEquals("log $seed", ForegroundTime.totals(events, 0, end), ForegroundTime.totals(moved, later, end + later))
    }

    @Test
    fun `a clock that goes back gives no app less than nothing`() {
        for (seed in 1L..LOGS) {
            // The same events with their times in any order, as after the clock is set back.
            val random = Random(seed)
            val events = log(seed).map { it.copy(time = random.nextInt(200_000).toLong()) }
            val totals = ForegroundTime.totals(events, 0, 200_000)
            assertTrue("log $seed: $totals", totals.values.all { it > 0 })
        }
    }

    @Test
    fun `an app's visible time is never counted twice, and none of it is longer than the stretch (#243)`() = everyLog { seed, events, end ->
        for (stops in listOf(true, false)) {
            val visits = ForegroundTime.visibleVisits(events, 0, end, stops)
            visits.forEach { (app, list) ->
                list.zipWithNext().forEach { (a, b) -> assertTrue("log $seed, $app: $a and $b", a.end <= b.start) }
                assertTrue("log $seed, $app", list.sumOf { it.length } <= end)
            }
            assertEquals("log $seed", visits.mapValues { (_, list) -> list.sumOf { it.length } }, ForegroundTime.visibleTotals(events, 0, end, stops))
        }
    }

    @Test
    fun `an app is visible at least while it is in front (#243)`() = everyLog { seed, events, end ->
        for (stops in listOf(true, false)) {
            val visible = ForegroundTime.visibleVisits(events, 0, end, stops)
            ForegroundTime.visits(events, 0, end).forEach { (app, list) ->
                list.forEach { v ->
                    val covered = visible[app].orEmpty().filter { it.end > v.start && it.start < v.end }
                        .sumOf { minOf(it.end, v.end) - maxOf(it.start, v.start) }
                    assertEquals("log $seed, $app at $v", v.length, covered)
                }
            }
        }
    }

    @Test
    fun `nothing is visible from the screen going off until an app resumes (#243)`() = everyLog { seed, events, end ->
        val visits = ForegroundTime.visibleVisits(events, 0, end).values.flatten()
        for (off in events.filter { it.kind == SCREEN_OFF || it.kind == STARTUP }) {
            val resumed = events.firstOrNull { it.kind == RESUMED && it.time > off.time }?.time ?: end
            visits.forEach { assertTrue("log $seed: $it in ${off.time} to $resumed", it.end <= off.time || it.start >= resumed) }
        }
    }

    /**
     * A log as Android keeps it, with the instance of each screen, from [seed]. The usage log
     * that Meadow reads has no instances, so two instances of one screen look the same.
     */
    private fun instanceLog(seed: Long, length: Int = 60): List<Pair<ScreenEvent, Int>> {
        val random = Random(seed)
        val instances = ArrayList<Pair<String, String>>()
        var time = 0L
        return List(length) {
            time += if (random.nextInt(4) == 0) 0 else 1 + random.nextInt(5_000).toLong()
            val kind = when (random.nextInt(10)) {
                in 0..4 -> RESUMED
                in 5..6 -> PAUSED
                7 -> STOPPED
                8 -> SCREEN_OFF
                else -> STARTUP
            }
            if (kind == SCREEN_OFF || kind == STARTUP) return@List ScreenEvent(time, kind, "android") to -1
            if (instances.isEmpty() || (kind == RESUMED && random.nextInt(3) == 0)) {
                instances += apps[random.nextInt(apps.size)] to listOf("Main", "Detail")[random.nextInt(2)]
            }
            val instance = random.nextInt(instances.size)
            val (app, screen) = instances[instance]
            ScreenEvent(time, kind, app, screen) to instance
        }
    }

    /**
     * The apps that Android's own visible time counts from [time] on: each instance from its resume
     * or pause until its stop, in the order of the log. A startup ends all of them.
     */
    private fun androidVisible(log: List<Pair<ScreenEvent, Int>>, time: Long): Set<String> {
        val visible = LinkedHashMap<Int, String>()
        for ((event, instance) in log.takeWhile { it.first.time <= time }) {
            when (event.kind) {
                RESUMED, PAUSED -> visible[instance] = event.packageName
                STOPPED -> visible.remove(instance)
                STARTUP -> visible.clear()
                SCREEN_OFF -> Unit
            }
        }
        return visible.values.toSet()
    }

    @Test
    fun `an app is visible only while Android's own visible time counts it, or while it is in front (#243)`() {
        for (seed in 1L..LOGS) {
            val log = instanceLog(seed)
            val events = log.map { it.first }
            val end = events.last().time + 10_000
            val visible = ForegroundTime.visibleVisits(events, 0, end)
            val front = ForegroundTime.visits(events, 0, end)
            fun List<Visit>?.has(time: Long) = orEmpty().any { time >= it.start && time < it.end }
            // Each count changes only at an event, so each event's time stands for the time up to the next.
            for (time in (listOf(0L) + events.map { it.time }).distinct()) {
                val android = androidVisible(log, time)
                visible.filter { (_, visits) -> visits.has(time) }.keys.forEach { app ->
                    assertTrue("log $seed, $app at $time", app in android || front[app].has(time))
                }
            }
        }
    }

    private companion object {
        const val LOGS = 2_000L
    }
}

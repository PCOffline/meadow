package dev.pcoffline.meadow.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Android's own daily totals as a second measure of today's time (#243). */
class DailyTotalsTest {
    private val hour = 60 * 60_000L
    private val dayStart = 100 * 24 * hour
    private val now = dayStart + 20 * hour
    private val game = "com.example.game"
    private val chat = "com.example.chat"

    private fun noLog(until: Long): Map<String, Long> = error("The log isn't needed, but was read until $until")

    @Test
    fun `a total that starts today counts each app's time in it`() {
        val lines = listOf(DailyLine(game, dayStart, now, 3 * hour), DailyLine(chat, dayStart, now, hour))
        assertEquals(mapOf(game to 3 * hour, chat to hour), DailyTotals.today(lines, dayStart, now, ::noLog))
    }

    @Test
    fun `a total that starts yesterday also holds yesterday's time, so it isn't used`() {
        val lines = listOf(DailyLine(game, dayStart - 2 * hour, now, 5 * hour))
        assertNull(DailyTotals.today(lines, dayStart, now, ::noLog))
        assertNull(DailyTotals.today(emptyList(), dayStart, now, ::noLog))
    }

    @Test
    fun `the log counts the part of today before the first total`() {
        val start = dayStart + 3 * hour
        val lines = listOf(DailyLine(game, start, now, 2 * hour))
        var asked = 0L
        val log = { until: Long -> asked = until; mapOf(game to hour, chat to 30 * 60_000L, "com.example.quiet" to 0L) }
        assertEquals(mapOf(game to 3 * hour, chat to 30 * 60_000L), DailyTotals.today(lines, dayStart, now, log))
        assertEquals(start, asked)
    }

    @Test
    fun `totals that follow each other add up, and one that overlaps an earlier one is left out`() {
        val second = dayStart + 10 * hour
        val lines = listOf(
            DailyLine(game, dayStart, second, hour),
            DailyLine(game, second, now, 2 * hour),
            DailyLine(game, second - hour, now, 9 * hour),
        )
        assertEquals(mapOf(game to 3 * hour), DailyTotals.today(lines, dayStart, now, ::noLog))
    }

    @Test
    fun `a total that starts after now, as after the clock is set back, isn't used`() {
        assertNull(DailyTotals.today(listOf(DailyLine(game, now + hour, now + 2 * hour, hour)), dayStart, now, ::noLog))
    }

    @Test
    fun `only a limited app's larger time raises it`() {
        val log = mapOf(game to 5 * 60_000L, chat to hour)
        val android = mapOf(game to 30 * 60_000L, chat to 2 * hour, "com.example.feed" to hour)
        assertEquals(mapOf(game to 30 * 60_000L), DailyTotals.raised(log, android, setOf(game, "com.example.feed2")))
        assertEquals(mapOf(chat to 2 * hour), DailyTotals.raised(log, android, setOf(chat)))
        assertEquals(emptyMap<String, Long>(), DailyTotals.raised(log, null, setOf(game)))
        assertEquals(emptyMap<String, Long>(), DailyTotals.raised(log, mapOf(game to 60_000L), setOf(game)))
    }

    @Test
    fun `the larger time of each app is kept`() {
        assertEquals(
            mapOf(game to 2L, chat to 3L, "com.example.feed" to 1L),
            DailyTotals.largest(mapOf(game to 2L, chat to 1L), mapOf(game to 1L, chat to 3L, "com.example.feed" to 1L)),
        )
    }
}

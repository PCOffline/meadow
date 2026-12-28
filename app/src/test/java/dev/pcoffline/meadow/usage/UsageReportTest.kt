package dev.pcoffline.meadow.usage

import dev.pcoffline.meadow.usage.UsageReport.PAUSED
import dev.pcoffline.meadow.usage.UsageReport.RESUMED
import dev.pcoffline.meadow.usage.UsageReport.SCREEN_OFF
import dev.pcoffline.meadow.usage.UsageReport.STOPPED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** A usage report (#243) shows each limited app's time by each measure, and what covered it. */
class UsageReportTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(h: Int, m: Int, s: Int = 0) = LocalDateTime.of(2026, 12, 21, h, m, s).atZone(zone).toInstant().toEpochMilli()

    private val game = "com.example.poker"
    private val booster = "com.samsung.android.game.gos"
    private val chat = "com.example.chat"

    // Game Booster opens over the game; the game pauses, but stays on screen until it stops.
    private val events = listOf(
        LogEvent(at(8, 0), RESUMED, chat, "$chat.Main"),
        LogEvent(at(8, 5), PAUSED, chat, "$chat.Main"),
        LogEvent(at(9, 14, 2), RESUMED, game, "$game.TableActivity"),
        LogEvent(at(9, 31, 40), RESUMED, booster, "$booster.GameToolsActivity"),
        LogEvent(at(9, 31, 40), PAUSED, game, "$game.TableActivity"),
        LogEvent(at(9, 40), RESUMED, chat, "$chat.Main"),
        LogEvent(at(9, 41), PAUSED, chat, "$chat.Main"),
        LogEvent(at(10, 2, 31), STOPPED, game, "$game.TableActivity"),
        LogEvent(at(10, 3), RESUMED, chat, "$chat.Main"),
        LogEvent(at(10, 4), SCREEN_OFF, "android", null),
    )

    private fun report(android: Long? = 41 * 60_000L, launchable: Set<String> = setOf(game, chat)) = UsageReport.text(
        apps = listOf(ReportedApp("Poker Night", game, 12 * 60_000L, 48 * 60_000L + 29_000L, android, 48 * 60_000L + 29_000L)),
        events = events,
        androidFrom = at(0, 12),
        launchable = launchable,
        now = at(14, 32),
        zone = zone,
        phone = "Samsung SM-A566B, Android 16",
        meadow = "3.4.0",
    )

    @Test
    fun `each limited app shows its time by each measure`() {
        val text = report()
        assertTrue(text, text.startsWith("Meadow usage report\nSaved: 21 December 2026, 14:32 UTC+02:00\nPhone: Samsung SM-A566B, Android 16\nMeadow 3.4.0\n"))
        assertTrue(text, text.contains("Poker Night (com.example.poker)\n"))
        assertTrue(text, text.contains("  Usage log:              0h 12m 00s\n"))
        assertTrue(text, text.contains("  Visible on screen:      0h 48m 29s\n"))
        assertTrue(text, text.contains("  Android's daily total:  0h 41m 00s (from 00:12)\n"))
        assertTrue(text, text.contains("  The limit uses:         0h 48m 29s\n"))
        assertTrue(report(android = null).contains("  Android's daily total:  none that starts today\n"))
    }

    @Test
    fun `the events while the app was on screen show what covered it, and other apps stay unnamed`() {
        val text = report()
        assertTrue(text, text.contains("    09:14:02  com.example.poker  resumed  .TableActivity\n"))
        assertTrue(text, text.contains("    09:31:40  com.samsung.android.game.gos  resumed  .GameToolsActivity\n"))
        assertTrue(text, text.contains("    09:40:00  another app  resumed\n"))
        assertTrue(text, text.contains("    10:02:31  com.example.poker  stopped  .TableActivity\n"))
        assertFalse("other apps' names and screens stay out: $text", text.contains(chat) || text.contains(".Main"))
        // Before the game opened, and after it stopped, other apps' events aren't shown.
        assertFalse(text, text.contains("08:00:00") || text.contains("10:03:00"))
    }

    @Test
    fun `an app's visit ends when it pauses, on a phone that logs no stops`() {
        val shown = UsageReport.eventsAround(game, events.filter { it.type != STOPPED }, stopsLogged = false)
        assertEquals(listOf(at(9, 14, 2), at(9, 31, 40), at(9, 31, 40)), shown.map { it.time })
    }

    @Test
    fun `an app with no events today says so`() {
        val text = UsageReport.text(
            listOf(ReportedApp("Feed", "com.example.feed", 0L, 0L, null, 0L)), events, null, emptySet(), at(14, 32), zone, "Pixel", "3.4.0",
        )
        assertTrue(text, text.contains("  Events:\n    none today\n"))
    }

    @Test
    fun `the system's and the phone maker's packages keep their names, unless they're apps with an icon`() {
        assertTrue(UsageReport.keepsName("android", emptySet()))
        assertTrue(UsageReport.keepsName("com.android.systemui", emptySet()))
        assertTrue(UsageReport.keepsName(booster, emptySet()))
        assertFalse(UsageReport.keepsName("com.samsung.android.game.gamehome", setOf("com.samsung.android.game.gamehome")))
        assertFalse(UsageReport.keepsName(chat, emptySet()))
    }

    @Test
    fun `a duration shows hours, minutes and seconds`() {
        assertEquals("1h 02m 03s", UsageReport.duration(3_723_000L))
        assertEquals("0h 00m 00s", UsageReport.duration(-5L))
    }
}

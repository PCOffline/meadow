package dev.pcoffline.meadow.usage

import dev.pcoffline.meadow.usage.ScreenEvent.Kind.PAUSED
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.RESUMED
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.SCREEN_OFF
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.STARTUP
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.STOPPED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundTimeTest {
    private fun e(time: Long, kind: ScreenEvent.Kind, pkg: String = "a", screen: String? = null) =
        ScreenEvent(time, kind, pkg, screen)

    @Test
    fun `moving between an app's own screens keeps counting`() {
        // A splash screen hands over to the main one; its pause and stop arrive after the new resume.
        val events = listOf(
            e(0, RESUMED, screen = "Splash"),
            e(100, RESUMED, screen = "Main"),
            e(110, PAUSED, screen = "Splash"),
            e(120, PAUSED, screen = "Splash"),
            e(900, PAUSED, screen = "Main"),
        )
        assertEquals(mapOf("a" to 900L), ForegroundTime.totals(events, start = 0, end = 1_000))
        assertEquals("a", ForegroundTime.foregroundAfter(null, events.dropLast(1)))
        assertNull(ForegroundTime.foregroundAfter(null, events))
    }

    @Test
    fun `an app open when the battery died isn't counted until the phone is back on`() {
        val events = listOf(e(100, RESUMED), e(5_000, STARTUP, "android"), e(5_100, SCREEN_OFF, "android"))
        assertEquals(emptyMap<String, Long>(), ForegroundTime.totals(events, start = 0, end = 10_000))
        assertNull(ForegroundTime.foregroundAfter("a", listOf(e(5_000, STARTUP, "android"))))
    }

    @Test
    fun `counts time between resume and pause`() {
        val totals = ForegroundTime.totals(listOf(e(100, RESUMED), e(400, PAUSED)), start = 0, end = 1_000)
        assertEquals(mapOf("a" to 300L), totals)
    }

    @Test
    fun `an app still open is counted up to the end`() {
        val totals = ForegroundTime.totals(listOf(e(600, RESUMED)), start = 0, end = 1_000)
        assertEquals(400L, totals["a"])
    }

    @Test
    fun `time before the window starts is not counted`() {
        val totals = ForegroundTime.totals(listOf(e(-500, RESUMED), e(200, PAUSED)), start = 0, end = 1_000)
        assertEquals(200L, totals["a"])
    }

    @Test
    fun `switching apps closes the previous one`() {
        val events = listOf(e(0, RESUMED, "a"), e(100, PAUSED, "a"), e(100, RESUMED, "b"), e(250, PAUSED, "b"))
        assertEquals(mapOf("a" to 100L, "b" to 150L), ForegroundTime.totals(events, start = 0, end = 1_000))
    }

    @Test
    fun `a pause from a background app does not stop the foreground one`() {
        val events = listOf(e(0, RESUMED, "a"), e(50, PAUSED, "b"), e(100, PAUSED, "a"))
        assertEquals(mapOf("a" to 100L), ForegroundTime.totals(events, start = 0, end = 1_000))
    }

    @Test
    fun `screen off stops the clock`() {
        val events = listOf(e(0, RESUMED), e(300, SCREEN_OFF, "android"))
        assertEquals(300L, ForegroundTime.totals(events, start = 0, end = 1_000)["a"])
    }

    @Test
    fun `resuming the same app twice is one session`() {
        val events = listOf(e(0, RESUMED), e(100, RESUMED), e(200, PAUSED))
        assertEquals(200L, ForegroundTime.totals(events, start = 0, end = 1_000)["a"])
    }

    @Test
    fun `foreground replay follows resumes, pauses and screen off`() {
        assertEquals("b", ForegroundTime.foregroundAfter("a", listOf(e(1, RESUMED, "b"))))
        assertNull(ForegroundTime.foregroundAfter("a", listOf(e(1, PAUSED, "a"))))
        assertEquals("a", ForegroundTime.foregroundAfter("a", listOf(e(1, PAUSED, "b"))))
        assertNull(ForegroundTime.foregroundAfter("a", listOf(e(1, SCREEN_OFF, "x"))))
        assertEquals("a", ForegroundTime.foregroundAfter("a", emptyList()))
    }

    @Test
    fun `visits are each app's stretches on screen, clipped to the window, in order`() {
        val events = listOf(
            e(100, RESUMED), e(400, PAUSED),
            e(500, RESUMED, "b"), e(600, SCREEN_OFF, "android"),
            e(700, RESUMED), e(800, RESUMED, "b"),
            e(1_200, RESUMED),
        )
        assertEquals(
            mapOf("a" to listOf(Visit(200, 400), Visit(700, 800), Visit(1_200, 1_500)), "b" to listOf(Visit(500, 600), Visit(800, 1_200))),
            ForegroundTime.visits(events, start = 200, end = 1_500),
        )
        assertEquals(300L, Visit(1_200, 1_500).length)
    }

    // The event sequences that phones send (#243).

    @Test
    fun `a game under another app's overlay counts again when the overlay closes, though it never paused`() {
        // Game Booster (Samsung) or Game Turbo (Xiaomi) opens as an activity of its own.
        val events = listOf(e(0, RESUMED, "game", "Play"), e(100, RESUMED, "booster", "Panel"), e(300, PAUSED, "booster", "Panel"))
        assertEquals(mapOf("game" to 800L, "booster" to 200L), ForegroundTime.totals(events, start = 0, end = 1_000))
        assertEquals("game", ForegroundTime.foregroundAfter(null, events))
    }

    @Test
    fun `a translucent activity counts while it is on top, paused under it or not`() {
        val paused = listOf(
            e(0, RESUMED, "a", "Main"), e(100, RESUMED, "t", "Dialog"), e(100, PAUSED, "a", "Main"),
            e(400, PAUSED, "t", "Dialog"), e(400, RESUMED, "a", "Main"),
        )
        val notPaused = listOf(e(0, RESUMED, "a", "Main"), e(100, RESUMED, "t", "Dialog"), e(400, PAUSED, "t", "Dialog"))
        for (events in listOf(paused, notPaused)) {
            assertEquals(mapOf("a" to 700L, "t" to 300L), ForegroundTime.totals(events, start = 0, end = 1_000))
        }
    }

    @Test
    fun `in split screen, the half resumed last counts, and the other half after it pauses`() {
        val events = listOf(e(0, RESUMED, "a"), e(100, RESUMED, "b"), e(500, PAUSED, "b"))
        assertEquals(mapOf("a" to 600L, "b" to 400L), ForegroundTime.totals(events, start = 0, end = 1_000))
    }

    @Test
    fun `an app that goes to picture-in-picture stops counting, and the app in front counts`() {
        val events = listOf(e(0, RESUMED, "video", "Player"), e(200, PAUSED, "video", "Player"), e(200, RESUMED, "home", "Launcher"))
        assertEquals(mapOf("video" to 200L, "home" to 800L), ForegroundTime.totals(events, start = 0, end = 1_000))
    }

    @Test
    fun `a pause and a resume of the same millisecond count the same in either order`() {
        val switch = listOf(e(300, PAUSED, "a", "Main"), e(300, RESUMED, "b"))
        for (events in listOf(switch, switch.reversed())) {
            assertEquals(mapOf("a" to 300L, "b" to 700L), ForegroundTime.totals(listOf(e(0, RESUMED, "a", "Main")) + events, start = 0, end = 1_000))
        }
        // The same screen paused and resumed again: one visit, whichever is written first.
        val again = listOf(e(300, PAUSED, "a", "Main"), e(300, RESUMED, "a", "Main"))
        for (events in listOf(again, again.reversed())) {
            assertEquals(mapOf("a" to listOf(Visit(0, 1_000))), ForegroundTime.visits(listOf(e(0, RESUMED, "a", "Main")) + events, start = 0, end = 1_000))
        }
    }

    @Test
    fun `an app's own ad screen keeps the app's visit going`() {
        val events = listOf(
            e(0, RESUMED, "game", "Main"), e(100, RESUMED, "game", "AdActivity"), e(110, PAUSED, "game", "Main"),
            e(600, PAUSED, "game", "AdActivity"), e(600, RESUMED, "game", "Main"),
        )
        assertEquals(mapOf("game" to listOf(Visit(0, 1_000))), ForegroundTime.visits(events, start = 0, end = 1_000))
    }

    @Test
    fun `the screen going off ends each resumed app, not only the one in front`() {
        // The keyguard and a shutdown come as the screen going off too (UsageTracker).
        // After the screen is on again, the app under the last one doesn't come back by itself.
        val events = listOf(e(0, RESUMED, "a"), e(100, RESUMED, "b"), e(400, SCREEN_OFF, "android"), e(500, PAUSED, "b"))
        assertEquals(mapOf("a" to 100L, "b" to 300L), ForegroundTime.totals(events, start = 0, end = 1_000))
        assertEquals(Front.NONE, ForegroundTime.frontAfter(Front.NONE, events))
        val restarted = listOf(e(0, RESUMED, "a"), e(100, RESUMED, "b"), e(400, STARTUP, "android"), e(500, PAUSED, "b"))
        assertEquals(Front.NONE, ForegroundTime.frontAfter(Front.NONE, restarted))
    }

    @Test
    fun `what is kept between reads holds each resumed app, so a later read finds the one under`() {
        val first = ForegroundTime.frontAfter(Front.NONE, listOf(e(0, RESUMED, "game", "Play"), e(100, RESUMED, "booster", "Panel")))
        assertEquals("booster", first.app)
        val second = ForegroundTime.frontAfter(first, listOf(e(300, PAUSED, "booster", "Panel")))
        assertEquals("game", second.app)
        // Read again from a little before, as the readers do: the same answer.
        assertEquals(second, ForegroundTime.frontAfter(second, listOf(e(300, PAUSED, "booster", "Panel"))))
        assertEquals(Front.NONE, Front.of(null))
        assertEquals("a", Front.of("a").app)
    }

    @Test
    fun `a game under another app's overlay is visible until it stops (#243)`() {
        // Game Booster opens over the game: the game pauses, but stays on screen.
        val events = listOf(
            e(0, RESUMED, "game", "Table"),
            e(1_000, RESUMED, "booster", "Tools"),
            e(1_000, PAUSED, "game", "Table"),
            e(4_000, PAUSED, "booster", "Tools"),
            e(4_000, STOPPED, "booster", "Tools"),
            e(4_000, RESUMED, "game", "Table"),
            e(9_000, PAUSED, "game", "Table"),
            e(9_100, STOPPED, "game", "Table"),
        )
        assertEquals(mapOf("game" to 9_100L, "booster" to 3_000L), ForegroundTime.visibleTotals(events, start = 0, end = 20_000))
        assertEquals(mapOf("game" to listOf(Visit(0, 9_100))), ForegroundTime.visibleVisits(events, 0, 20_000).filterKeys { it == "game" })
        // In front, the game counts only 6 seconds of the 9.
        assertEquals(6_000L, ForegroundTime.totals(events, 0, 20_000)["game"])
    }

    @Test
    fun `picture-in-picture and both halves of split screen are visible at once (#243)`() {
        val events = listOf(
            e(0, RESUMED, "video", "Player"),
            // The video goes to picture-in-picture: paused, still on screen.
            e(1_000, PAUSED, "video", "Player"),
            e(1_000, RESUMED, "feed", "Main"),
            // Split screen: the chat resumes in the other half, and the feed stays resumed.
            e(2_000, RESUMED, "chat", "Main"),
            e(5_000, STOPPED, "video", "Player"),
            e(6_000, SCREEN_OFF, "android"),
        )
        assertEquals(
            mapOf("video" to 5_000L, "feed" to 5_000L, "chat" to 4_000L),
            ForegroundTime.visibleTotals(events, start = 0, end = 10_000),
        )
    }

    @Test
    fun `before Android 10 the log has no stops, so a pause ends what is visible (#243)`() {
        val events = listOf(e(0, RESUMED, "game"), e(1_000, RESUMED, "booster"), e(1_000, PAUSED, "game"), e(4_000, PAUSED, "booster"))
        assertEquals(mapOf("game" to 1_000L, "booster" to 3_000L), ForegroundTime.visibleTotals(events, 0, 10_000, stopsLogged = false))
    }

    @Test
    fun `a stop of one of an app's screens leaves the app visible on its other screen (#243)`() {
        val events = listOf(
            e(0, RESUMED, "a", "Splash"),
            e(100, RESUMED, "a", "Main"),
            e(110, STOPPED, "a", "Splash"),
            e(900, STOPPED, "a", null),
        )
        assertEquals(mapOf("a" to listOf(Visit(0, 900))), ForegroundTime.visibleVisits(events, 0, 1_000))
        assertEquals(mapOf("a" to listOf(Visit(200, 900))), ForegroundTime.visibleVisits(events, 200, 1_000))
    }

    @Test
    fun `a screen that resumes and then stops in one millisecond is no longer visible (#243)`() {
        // A screen that opens another app's screen and closes at once, all in one millisecond.
        val events = listOf(
            e(0, RESUMED, "game", "Table"),
            e(5_000, PAUSED, "game", "Table"),
            e(5_000, RESUMED, "game", "Table"),
            e(5_000, STOPPED, "game", "Table"),
            e(5_000, RESUMED, "browser", "Page"),
        )
        // Android's own visible time ends the game's screen at its stop: so does Meadow's.
        assertEquals(mapOf("game" to 5_000L, "browser" to 5_000L), ForegroundTime.visibleTotals(events, start = 0, end = 10_000))
    }

    @Test
    fun `nothing is visible after the screen goes off, or before a phone that lost power starts (#243)`() {
        val events = listOf(e(0, RESUMED, "a"), e(1_000, SCREEN_OFF, "android"), e(2_000, RESUMED, "b"), e(9_000, STARTUP, "android"))
        // b was visible until the last event before the startup: its own resume.
        assertEquals(mapOf("a" to 1_000L), ForegroundTime.visibleTotals(events, 0, 20_000))
    }
}

package dev.pcoffline.meadow.usage

import dev.pcoffline.meadow.usage.ScreenEvent.Kind.PAUSED
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.RESUMED
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.SCREEN_OFF
import dev.pcoffline.meadow.usage.ScreenEvent.Kind.STARTUP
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
        val events = listOf(e(0, RESUMED, "a"), e(100, RESUMED, "b"), e(250, PAUSED, "b"))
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
}

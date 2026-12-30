package dev.pcoffline.meadow.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A page that shows today goes on to the next day at midnight, while it stays open. */
@OptIn(ExperimentalCoroutinesApi::class)
class TodayKeysTest {
    @Test
    fun `the next day comes within a minute of midnight, and each day comes once`() = runTest {
        var day = "2026-12-29"
        val seen = mutableListOf<String>()
        backgroundScope.launch { Days.todayKeys { day }.toList(seen) }
        runCurrent()
        advanceTimeBy(10 * 60_000L)
        assertEquals(listOf("2026-12-29"), seen)
        day = "2026-12-30"
        advanceTimeBy(60_001L)
        assertEquals(listOf("2026-12-29", "2026-12-30"), seen)
    }
}

package dev.pcoffline.meadow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A time to come when an app opens: its clock, its parts on each day, and two of them at once. */
class OpenTimeTest {
    private val wednesday = LocalDate.of(2026, 10, 14)
    private fun at(from: Int, minutes: Int, day: LocalDate = wednesday, total: Int? = null) = OpenTime(Days.key(day), from, minutes, total)

    @Test
    fun `one that passes midnight ends on the next day`() {
        val zone = ZoneId.of("Europe/Berlin")
        val late = at(23 * 60, 120)
        assertEquals(60, late.to)
        assertEquals(120 * 60_000L, late.endMillis(zone) - late.startMillis(zone))
        assertEquals(late.endMillis(zone), at(60, 30, wednesday.plusDays(1)).startMillis(zone))
    }

    @Test
    fun `two overlap only when they share a minute, also past midnight`() {
        val late = at(23 * 60, 120)
        assertTrue(late.overlaps(at(30, 60, wednesday.plusDays(1))))
        assertFalse(late.overlaps(at(60, 60, wednesday.plusDays(1))))
        assertFalse(late.overlaps(at(22 * 60, 60)))
    }

    @Test
    fun `each day gets the part of it that falls on it, and no more than its total`() {
        val late = at(23 * 60, 180)
        assertEquals(60, late.minutesOn(wednesday))
        assertEquals(120, late.minutesOn(wednesday.plusDays(1)))
        assertEquals(0, late.minutesOn(wednesday.minusDays(1)))
        assertEquals(0, late.minutesOn(wednesday.plusDays(2)))
        assertEquals(45, late.copy(totalMinutes = 45).minutesOn(wednesday.plusDays(1)))
    }

    @Test
    fun `stored fields without a day, a start or a length are none`() {
        assertEquals(at(0, 180, total = 60), OpenTime.fromFirestore("2026-10-14", 0, 180, 60, null))
        assertNull(OpenTime.fromFirestore(null, 0, 180, null, null))
        assertNull(OpenTime.fromFirestore("2026-14-14", 0, 180, null, null))
        assertNull(OpenTime.fromFirestore("2026-10-14", null, 180, null, null))
        assertNull(OpenTime.fromFirestore("2026-10-14", 0, null, null, null))
    }

    @Test
    fun `a request for one waits until it starts, however long ago it was asked`() {
        val now = 1_800_000_000_000L
        val asked = now - 2 * RequestStatus.TTL_MS
        assertEquals(RequestStatus.PENDING, RequestStatus.effective(RequestStatus.PENDING, asked, now, startsAtMillis = now + 1))
        assertEquals(RequestStatus.EXPIRED, RequestStatus.effective(RequestStatus.PENDING, now - 1, now, startsAtMillis = now))
        assertEquals(RequestStatus.APPROVED, RequestStatus.effective(RequestStatus.APPROVED, asked, now, startsAtMillis = now))
    }
}

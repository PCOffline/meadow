package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class AppBudgetTest {
    private val minute = 60_000L

    private fun budget(
        daily: Int = 30,
        weekly: Int = 0,
        usedToday: Long = 0,
        usedWeek: Long = usedToday,
        bonusToday: Int = 0,
        bonusWeek: Int = bonusToday,
        emergencyUntil: Long = 0,
    ) = AppBudget(AppLimit("app", "App", daily, weekly), usedToday, usedWeek, bonusToday, bonusWeek, emergencyUntil)

    @Test
    fun `today's allowance includes extra time and follows the tighter limit`() {
        assertEquals(45 * minute, budget(usedToday = 10 * minute, bonusToday = 15).allowedTodayMs)
        // Weekly only: what today allows is what's spent plus what's left this week.
        assertEquals(50 * minute, budget(daily = 0, weekly = 120, usedToday = 20 * minute, usedWeek = 90 * minute).allowedTodayMs)
        assertEquals(null, budget(daily = 0, weekly = 0).allowedTodayMs)
    }

    @Test
    fun `remaining time counts down from the daily limit`() {
        val b = budget(usedToday = 10 * minute)
        assertEquals(20 * minute, b.remainingMs)
        assertFalse(b.exhausted)
    }

    @Test
    fun `used up means exhausted`() {
        assertTrue(budget(usedToday = 30 * minute).exhausted)
        assertTrue(budget(usedToday = 45 * minute).exhausted)
        assertEquals(0L, budget(usedToday = 45 * minute).remainingMs)
    }

    @Test
    fun `extra time from a Bumblebee is added`() {
        val b = budget(usedToday = 30 * minute, bonusToday = 15)
        assertFalse(b.exhausted)
        assertEquals(15 * minute, b.remainingMs)
    }

    @Test
    fun `the tighter of daily and weekly wins`() {
        val b = budget(daily = 60, weekly = 120, usedToday = 10 * minute, usedWeek = 100 * minute)
        assertEquals(20 * minute, b.remainingMs)
        assertTrue(b.weeklyIsTighter)
    }

    @Test
    fun `no limits means unlimited`() {
        val b = budget(daily = 0, weekly = 0, usedToday = 999 * minute)
        assertEquals(Long.MAX_VALUE, b.remainingMs)
        assertFalse(b.exhausted)
    }

    @Test
    fun `an emergency unlock keeps an exhausted app open`() {
        val b = budget(usedToday = 40 * minute, emergencyUntil = System.currentTimeMillis() + 10 * minute)
        assertTrue(b.emergency)
        assertFalse(b.exhausted)
        val ended = budget(usedToday = 40 * minute, emergencyUntil = System.currentTimeMillis() - 1)
        assertFalse(ended.emergency)
        assertTrue(ended.exhausted)
    }

    @Test
    fun `used fraction is capped at one`() {
        assertEquals(0.5f, budget(usedToday = 15 * minute).usedFraction, 0.001f)
        assertEquals(1f, budget(usedToday = 90 * minute).usedFraction, 0.001f)
    }

    @Test
    fun `outside its hours an app rests even with time left`() {
        val b = AppBudget(AppLimit("app", "App", 30, 0), 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = 60 * minute)
        assertEquals(0L, b.remainingMs)
        assertTrue(b.exhausted)
        assertTrue(b.restingByHours)
    }

    @Test
    fun `the end of the allowed hours counts down like a limit`() {
        val b = AppBudget(AppLimit("app", "App", 30, 0), 10 * minute, 10 * minute, 0, 0, untilScheduleChangeMs = 5 * minute)
        assertEquals(5 * minute, b.remainingMs)
        assertFalse(b.restingByHours)
    }

    @Test
    fun `extra time from a Bumblebee can be used outside the hours`() {
        val b = AppBudget(
            AppLimit("app", "App", 30, 0), 0, 0, 15, 15,
            outsideHours = true, untilScheduleChangeMs = 60 * minute, outsideHoursAllowanceMs = 15 * minute,
        )
        assertEquals(15 * minute, b.remainingMs)
        assertFalse(b.exhausted)
    }

    @Test
    fun `a day's own limit replaces the everyday one`() {
        val b = AppBudget(AppLimit("app", "App", 30, 0), 40 * minute, 40 * minute, 0, 0, dailyMinutesToday = 120)
        assertEquals(80 * minute, b.remainingMs)
        assertEquals(120 * minute, b.dailyAllowedMs)
        val free = AppBudget(AppLimit("app", "App", 30, 0), 40 * minute, 40 * minute, 0, 0, dailyMinutesToday = 0)
        assertEquals(null, free.allowedTodayMs)
        assertFalse(free.exhausted)
    }

    @Test
    fun `a used-up cap rests the app until its hours end, and it sleeps rather than wilts`() {
        val b = AppBudget(AppLimit("app", "App", 60, 0), 30 * minute, 30 * minute, 0, 0, capRemainingMs = 0, untilCapEndsMs = 90 * minute)
        assertEquals(0L, b.remainingMs)
        assertTrue(b.exhausted)
        assertTrue(b.restingByCap)
        assertTrue(b.sleeping)
        assertEquals(90 * minute, b.wakesInMs)
        assertFalse(b.restingByHours)
        // The tightest of everything decides.
        val tight = AppBudget(AppLimit("app", "App", 60, 0), 50 * minute, 50 * minute, 0, 0, capRemainingMs = 20 * minute, untilCapEndsMs = 60 * minute)
        assertEquals(10 * minute, tight.remainingMs)
        assertFalse(tight.restingByCap)
        // With the day used up as well, it's simply used up: it wilts.
        val done = AppBudget(AppLimit("app", "App", 60, 0), 60 * minute, 60 * minute, 0, 0, capRemainingMs = 0, untilCapEndsMs = 60 * minute)
        assertFalse(done.sleeping)
        // An emergency unlock keeps it awake.
        val unlocked = b.copy(emergencyUntilMillis = System.currentTimeMillis() + 60 * minute)
        assertFalse(unlocked.restingByCap)
        assertFalse(unlocked.sleeping)
    }

    /** 14 December 2026 is a Monday. */
    private fun monday(hour: Int, minutes: Int = 0) = ZonedDateTime.of(2026, 12, 14, hour, minutes, 0, 0, ZoneOffset.UTC)

    /** Open 9:00 to 11:00, 12:00 to 14:00 and 17:00 to 22:00, but closed on Tuesdays. */
    private val split = Schedule(
        (1..7).associateWith { day ->
            if (day == 2) emptyList() else listOf(TimeWindow(9 * 60, 11 * 60), TimeWindow(12 * 60, 14 * 60), TimeWindow(17 * 60, 22 * 60))
        },
    )
    private val splitDay = AppLimit("app", "App", 60, 0, schedule = split)

    @Test
    fun `after a used-up cap it wakes when the hours are next open`() {
        // 10:00, with a cap until 14:00.
        val b = AppBudget(
            splitDay, 15 * minute, 15 * minute, 0, 0, untilScheduleChangeMs = 60 * minute, untilDayEndsMs = 840 * minute,
            capRemainingMs = 0, untilCapEndsMs = 240 * minute,
        )
        assertEquals(420 * minute, b.withHoursAfterRest(monday(10)).wakesInMs)
        // In the gap from 11:00 that the cap goes on over, the end of the gap doesn't open it.
        val gap = b.copy(outsideHours = true, untilScheduleChangeMs = 30 * minute, untilCapEndsMs = 150 * minute)
        assertTrue(gap.restingByHours)
        assertEquals(330 * minute, gap.withHoursAfterRest(monday(11, 30)).wakesInMs)
        // With time left in the cap, the end of the gap does.
        assertEquals(30 * minute, gap.copy(capRemainingMs = 5 * minute).withHoursAfterRest(monday(11, 30)).wakesInMs)
        // Extra time for outside the hours opens it when the cap ends.
        assertEquals(240 * minute, b.copy(outsideHoursAllowanceMs = 15 * minute).withHoursAfterRest(monday(10)).wakesInMs)
        // A cap that ends within the hours, and an app with no hours.
        assertEquals(180 * minute, b.copy(untilCapEndsMs = 180 * minute).withHoursAfterRest(monday(10)).wakesInMs)
        assertEquals(240 * minute, b.copy(limit = splitDay.copy(schedule = null)).withHoursAfterRest(monday(10)).wakesInMs)
    }

    @Test
    fun `after a break it wakes when the hours are next open`() {
        // 13:40, with a break of 40 minutes: the hours end at 14:00.
        val b = AppBudget(
            splitDay, 30 * minute, 30 * minute, 0, 0, untilScheduleChangeMs = 20 * minute, untilDayEndsMs = 620 * minute,
            breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 40 * minute,
        )
        assertTrue(b.restingByBreak)
        assertTrue(b.withHoursAfterRest(monday(13, 40)).wakesInMs!! in 199 * minute..200 * minute)
        // A break that goes on after a used-up cap ends, or after the hours start.
        val cap = b.copy(limit = splitDay.copy(schedule = null), capRemainingMs = 0, untilCapEndsMs = 10 * minute)
        assertTrue(cap.wakesInMs!! in 39 * minute..40 * minute)
        val closed = b.copy(outsideHours = true, untilScheduleChangeMs = 10 * minute)
        assertTrue(closed.withHoursAfterRest(monday(16, 50)).wakesInMs!! in 39 * minute..40 * minute)
    }

    @Test
    fun `with today's time used, it says when it opens only if tomorrow has no hours`() {
        val b = AppBudget(splitDay, 60 * minute, 60 * minute, 0, 0, untilScheduleChangeMs = 60 * minute, untilDayEndsMs = 840 * minute)
        // From Monday, closed on Tuesday: Wednesday at 9:00. Extra time for outside the hours is Monday's only.
        for (used in listOf(b, b.copy(outsideHoursAllowanceMs = 15 * minute))) {
            val monday = used.withHoursAfterRest(monday(10))
            assertTrue(monday.opensAfterTomorrow)
            assertEquals(840 * minute + 33 * 60 * minute, monday.wakesInMs)
        }
        assertFalse(b.withHoursAfterRest(monday(10).plusDays(2)).opensAfterTomorrow)
        // Closed on Tuesday alone, seen from a clock that is between two milliseconds.
        val tuesday = b.copy(limit = splitDay.copy(schedule = Schedule(mapOf(2 to emptyList()))))
        assertTrue(tuesday.withHoursAfterRest(monday(10).plusNanos(500_000)).opensAfterTomorrow)
    }

    @Test
    fun `of the caps that are used up, the one that ends last decides`() {
        val cap = TimeCap(listOf(1), 600, 900, 30)
        val early = CapOn(cap, endsAt = 100, leftMs = -5 * minute)
        val late = CapOn(cap, endsAt = 200, leftMs = 0)
        val open = CapOn(cap, endsAt = 300, leftMs = 5 * minute)
        assertEquals(late, decidingCap(listOf(early, late, open)))
        assertEquals(open, decidingCap(listOf(open, open.copy(leftMs = 6 * minute))))
    }

    @Test
    fun `outside its hours it sleeps until they start`() {
        val b = AppBudget(AppLimit("app", "App", 30, 0), 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = 60 * minute)
        assertTrue(b.sleeping)
        assertEquals(60 * minute, b.wakesInMs)
        assertEquals(null, b.copy(untilScheduleChangeMs = Long.MAX_VALUE / 2).wakesInMs)
    }

    @Test
    fun `outside its hours with no time left it wilts, and during an emergency it neither sleeps nor rests`() {
        val spent = AppBudget(AppLimit("app", "App", 30, 0), 30 * minute, 30 * minute, 0, 0, outsideHours = true, untilScheduleChangeMs = 60 * minute)
        assertFalse(spent.restingByHours)
        assertFalse(spent.sleeping)
        assertTrue(spent.exhausted)

        val unlocked = AppBudget(
            AppLimit("app", "App", 30, 0), 0, 0, 0, 0, emergencyUntilMillis = System.currentTimeMillis() + 60 * minute,
            outsideHours = true, untilScheduleChangeMs = 60 * minute,
        )
        assertTrue(unlocked.restingByHours)
        assertFalse(unlocked.sleeping)
        assertFalse(unlocked.exhausted)
    }

    @Test
    fun `a sleeping app wakes when its hours change, or never within a week`() {
        val hours = AppBudget(AppLimit("app", "App", 0, 0), 0, 0, 0, 0, outsideHours = true, untilScheduleChangeMs = null)
        assertEquals(null, hours.wakesInMs)
        val cap = AppBudget(AppLimit("app", "App", 60, 0), 0, 0, 0, 0, capRemainingMs = 0, untilCapEndsMs = Long.MAX_VALUE / 2)
        assertTrue(cap.restingByCap)
        assertEquals(null, cap.wakesInMs)
        // A cap with nothing left but no day limit: the hours alone rest it.
        val onlyCap = AppBudget(AppLimit("app", "App", 0, 0), 0, 0, 0, 0, capRemainingMs = 0, untilCapEndsMs = 30 * minute)
        assertTrue(onlyCap.restingByCap)
        assertEquals(30 * minute, onlyCap.wakesInMs)
    }

    @Test
    fun `the weekly limit is tighter only when it has less left`() {
        assertTrue(budget(daily = 0, weekly = 120).weeklyIsTighter)
        assertFalse(budget(daily = 30, weekly = 0).weeklyIsTighter)
        assertFalse(budget(daily = 30, weekly = 120, usedToday = 10 * minute, usedWeek = 10 * minute).weeklyIsTighter)
        assertTrue(budget(daily = 60, weekly = 120, usedToday = 0, usedWeek = 100 * minute).weeklyIsTighter)
    }

    @Test
    fun `within its hours, the end of the hours and extra time both count`() {
        val b = AppBudget(AppLimit("app", "App", 0, 0), 0, 0, 0, 0, untilScheduleChangeMs = 20 * minute, outsideHoursAllowanceMs = 10 * minute)
        assertEquals(30 * minute, b.remainingMs)
        assertEquals(null, b.allowedTodayMs)
        val negative = b.copy(outsideHoursAllowanceMs = -5 * minute)
        assertEquals(20 * minute, negative.remainingMs)
    }

    private fun withBreaks(usedToday: Long, left: Long, until: Long = 0L, started: Long = 0L, daily: Int = 60, emergencyUntil: Long = 0L) =
        AppBudget(
            AppLimit("app", "App", daily, 0, breaks = Breaks(30, 60)), usedToday, usedToday, 0, 0, emergencyUntil,
            breakLeftMs = left, breakUntilMillis = until, useStartedAt = started,
        )

    @Test
    fun `a break is the nearer end in a use, and rests the app until it ends (#215)`() {
        val now = System.currentTimeMillis()
        val using = withBreaks(usedToday = 10 * minute, left = 12 * minute, started = now - 18 * minute)
        assertEquals(12 * minute, using.remainingMs)
        assertTrue(using.breakComesFirst)
        // Between uses, the day's time left is the news.
        assertFalse(withBreaks(usedToday = 10 * minute, left = 30 * minute).breakComesFirst)
        // When the day ends first, it's that.
        assertFalse(withBreaks(usedToday = 55 * minute, left = 12 * minute, started = now).breakComesFirst)

        val resting = withBreaks(usedToday = 30 * minute, left = 0, until = now + 40 * minute)
        assertTrue(resting.restingByBreak)
        assertTrue(resting.sleeping)
        assertTrue(resting.exhausted)
        assertTrue(resting.wakesInMs!! in 39 * minute..40 * minute)
        // The day's time used up is the reason, not the break.
        assertFalse(withBreaks(usedToday = 60 * minute, left = 0, until = now + 40 * minute).restingByBreak)
        // An emergency unlock opens it.
        assertFalse(withBreaks(usedToday = 30 * minute, left = 0, until = now + 40 * minute, emergencyUntil = now + minute).restingByBreak)
        // With breaks alone, the time until a break is the news even between uses.
        val alone = AppBudget(AppLimit("app", "App", 0, 0, breaks = Breaks(30, 60)), 0, 0, 0, 0, breakLeftMs = 30 * minute)
        assertTrue(alone.showsBreak)
        assertFalse(alone.breakComesFirst)
        assertFalse("between uses, the day's time is the news", withBreaks(usedToday = 10 * minute, left = 30 * minute).showsBreak)
        // Extra time during a break opens it.
        assertFalse(withBreaks(usedToday = 30 * minute, left = 5 * minute, until = now + 40 * minute).exhausted)
    }

    @Test
    fun `the time until a break says nothing when hours, a cap, an unlock or a break going on say more (#215)`() {
        val now = System.currentTimeMillis()
        val alone = AppLimit("app", "App", 0, 0, breaks = Breaks(30, 60))
        fun b(limit: AppLimit = alone, untilHours: Long? = null, cap: Long? = null, emergency: Long = 0L, until: Long = 0L) =
            AppBudget(limit, 0, 0, 0, 0, emergency, untilScheduleChangeMs = untilHours, capRemainingMs = cap, breakLeftMs = 30 * minute, breakUntilMillis = until)
        assertTrue(b().showsBreak)
        assertFalse(b(untilHours = 60 * minute).showsBreak)
        assertFalse(b(cap = 20 * minute).showsBreak)
        assertFalse(b(emergency = now + minute).showsBreak)
        assertFalse(b(until = now + minute).showsBreak)
        assertFalse(AppBudget(alone.copy(breaks = null), 0, 0, 0, 0).showsBreak)
        // No break time: not resting for a break, and nothing to wake for.
        assertFalse(AppBudget(alone, 0, 0, 0, 0).restingByBreak)
        // A cap used up rests it for the cap, not the break.
        val capped = AppBudget(alone, 0, 0, 0, 0, capRemainingMs = 0, untilCapEndsMs = 10 * minute, breakLeftMs = 0, breakUntilMillis = now + minute)
        assertFalse(capped.restingByBreak)
        assertTrue(capped.restingByCap)
    }

    @Test
    fun `the ask is for each limit that rests the app, the one that ends last first (#254)`() {
        val now = System.currentTimeMillis()
        val limit = AppLimit("app", "App", 60, 300)
        fun at(usedToday: Long, usedWeek: Long, extra: AppBudget.() -> AppBudget = { this }) =
            AppBudget(limit, usedToday, usedWeek, 0, 0, untilDayEndsMs = 5 * 60 * minute, untilWeekEndsMs = 50 * 60 * minute).extra()
        assertEquals(listOf(RestReason.DAY), at(60 * minute, 100 * minute).askReasons)
        assertEquals(listOf(RestReason.WEEK), at(20 * minute, 300 * minute).askReasons)
        assertEquals(listOf(RestReason.WEEK, RestReason.DAY), at(60 * minute, 300 * minute).askReasons)
        // On the week's last day, both end at midnight: the week is named first.
        assertEquals(listOf(RestReason.WEEK, RestReason.DAY), at(60 * minute, 300 * minute) { copy(untilWeekEndsMs = untilDayEndsMs) }.askReasons)
        // Outside the hours with today's time used: the hours open again tomorrow, after midnight.
        assertEquals(
            listOf(RestReason.HOURS, RestReason.DAY),
            at(60 * minute, 100 * minute) { copy(outsideHours = true, untilScheduleChangeMs = 15 * 60 * minute) }.askReasons,
        )
        assertEquals(listOf(RestReason.HOURS), at(0, 0) { copy(outsideHours = true, untilScheduleChangeMs = 60 * minute) }.askReasons)
        // Extra time left for outside the hours: they don't rest it, and today's time does.
        assertEquals(
            listOf(RestReason.DAY),
            at(60 * minute, 60 * minute) { copy(outsideHours = true, untilScheduleChangeMs = 60 * minute, outsideHoursAllowanceMs = minute) }.askReasons,
        )
        assertEquals(listOf(RestReason.CAP), at(0, 0) { copy(capRemainingMs = 0, untilCapEndsMs = 60 * minute) }.askReasons)
        // A break during today's last minutes: today's rest ends last.
        assertEquals(
            listOf(RestReason.DAY, RestReason.BREAK),
            at(60 * minute, 100 * minute) { copy(breakLeftMs = 0, breakUntilMillis = now + 30 * minute) }.askReasons,
        )
        assertEquals(listOf(RestReason.BREAK), at(0, 0) { copy(breakLeftMs = 0, breakUntilMillis = now + 30 * minute) }.askReasons)
    }

    @Test
    fun `an app that isn't resting asks for the limit that rests it next, and one with none asks for nothing (#254)`() {
        assertEquals(listOf(RestReason.DAY), budget(usedToday = 10 * minute).askReasons)
        assertEquals(listOf(RestReason.WEEK), budget(daily = 60, weekly = 120, usedToday = 10 * minute, usedWeek = 100 * minute).askReasons)
        // Equal time left: the week is named first.
        assertEquals(listOf(RestReason.WEEK), budget(daily = 60, weekly = 120, usedToday = 10 * minute, usedWeek = 70 * minute).askReasons)
        val hoursEndSoon = AppBudget(AppLimit("app", "App", 30, 0), 0, 0, 0, 0, untilScheduleChangeMs = 5 * minute)
        assertEquals(listOf(RestReason.HOURS), hoursEndSoon.askReasons)
        val capSoon = AppBudget(AppLimit("app", "App", 30, 0), 0, 0, 0, 0, capRemainingMs = 5 * minute, untilCapEndsMs = 60 * minute)
        assertEquals(listOf(RestReason.CAP), capSoon.askReasons)
        val breakSoon = AppBudget(AppLimit("app", "App", 0, 0), 0, 0, 0, 0, breakLeftMs = 5 * minute)
        assertEquals(listOf(RestReason.BREAK), breakSoon.askReasons)
        assertEquals(emptyList<RestReason>(), budget(daily = 0, weekly = 0).askReasons)
        // Hours that never change within a week don't count as a limit to ask about.
        val neverChanges = AppBudget(AppLimit("app", "App", 0, 0), 0, 0, 0, 0, untilScheduleChangeMs = Long.MAX_VALUE / 2)
        assertEquals(emptyList<RestReason>(), neverChanges.askReasons)
    }

    @Test
    fun `a time approved ahead stands in for the limits, and what the day allows stays as it was`() {
        val b = budget(usedToday = 45 * minute).copy(open = OpenNow(endsInMs = 120 * minute))
        assertFalse(b.exhausted)
        assertEquals(120 * minute, b.remainingMs)
        assertEquals(emptyList<RestReason>(), b.askReasons)
        assertEquals(45 * minute, b.allowedTodayMs)
        assertEquals(0f, b.usedFraction)
        // Its own total comes first when it is less than what is left.
        val total = b.copy(open = OpenNow(endsInMs = 120 * minute, totalLeftMs = 15 * minute, usedMs = 45 * minute))
        assertEquals(15 * minute, total.remainingMs)
        assertEquals(0.75f, total.usedFraction)
    }

    @Test
    fun `on a break in a time approved ahead, the app rests for that break`() {
        val own = Breaks(30, 15)
        val b = budget(usedToday = 45 * minute).copy(
            open = OpenNow(endsInMs = 120 * minute, breaks = own), breakLeftMs = 0, breakUntilMillis = System.currentTimeMillis() + 15 * minute,
        )
        assertTrue(b.exhausted)
        assertTrue(b.restingByBreak)
        assertEquals(listOf(RestReason.BREAK), b.askReasons)
        assertEquals(own, b.breaksNow)
        assertEquals(null, budget().breaksNow)
    }
}

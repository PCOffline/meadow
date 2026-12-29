package dev.pcoffline.meadow.enforcement

import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * When a resting app opens again, for random mixes of every kind of limit. Each answer is compared
 * with a walk through the days ahead, which asks each limit at each step whether it rests the app.
 */
class OpeningTimesTest {
    private val minute = 60_000L
    private val dayMinutes = TimeWindow.MINUTES_IN_DAY

    private fun Random.schedule(): Schedule? = if (nextInt(4) == 0) null else Schedule(
        (1..7).associateWith {
            List(nextInt(4)) {
                val from = nextInt(143) * 10
                TimeWindow(from, from + 10 * (1 + nextInt((dayMinutes - from) / 10)))
            }
        },
    )

    private fun Random.cap(): TimeCap {
        val from = nextInt(144) * 10
        return TimeCap((1..7).toList(), from, from + 60 + nextInt(138) * 10, 10)
    }

    @Test
    fun `a resting app opens at the first moment that no limit rests it`() {
        var resting = 0
        repeat(3_000) { seed ->
            val random = Random(seed)
            // From Monday 14 December 2026.
            val now = ZonedDateTime.of(2026, 12, 14 + random.nextInt(7), random.nextInt(24), random.nextInt(6) * 10, 0, 0, ZoneOffset.UTC)
            val minuteNow = now.hour * 60 + now.minute
            val schedule = random.schedule()
            val dayUsed = random.nextInt(4) == 0
            val weekUsed = random.nextInt(8) == 0
            val dayEnds = dayMinutes - minuteNow
            val weekEnds = dayEnds + random.nextInt(7) * dayMinutes
            // A break never ends at the same moment as another limit: the real clock moves on during the test.
            val breakEnds = if (random.nextInt(3) == 0) 5 + random.nextInt(48) * 10 else 0
            val extra = if (random.nextInt(4) == 0) 10 * minute else 0L
            val caps = List(random.nextInt(4)) { random.cap() }.mapNotNull { cap ->
                cap.startedDaysBack(now.dayOfWeek.value, minuteNow)?.let { back ->
                    CapOn(cap, endsAt = (cap.to - back * dayMinutes - minuteNow) * minute, leftMs = if (random.nextBoolean()) 0 else 5 * minute)
                }
            }
            val on = if (caps.isEmpty()) null else decidingCap(caps)
            // A time approved ahead opens the app whatever its limits are.
            val approved = if (random.nextInt(4) == 0) (1 + random.nextInt(200)) * 10 else null
            val approvedMinutes = 10 * (1 + random.nextInt(12))
            val budget = AppBudget(
                AppLimit("app", "App", 60, 300, schedule = schedule, breaks = Breaks(30, 60)),
                usedTodayMs = if (dayUsed) 60 * minute else 0, usedWeekMs = if (weekUsed) 300 * minute else 0, bonusTodayMinutes = 0, bonusWeekMinutes = 0,
                outsideHours = schedule != null && !schedule.allows(now),
                untilScheduleChangeMs = schedule?.let { it.untilChange(now)?.toMillis() ?: (Long.MAX_VALUE / 2) },
                outsideHoursAllowanceMs = extra, capRemainingMs = on?.leftMs, untilCapEndsMs = on?.endsAt,
                breakLeftMs = if (breakEnds > 0) 0 else 30 * minute,
                breakUntilMillis = if (breakEnds > 0) System.currentTimeMillis() + breakEnds * minute else 0L,
                untilDayEndsMs = dayEnds * minute, untilWeekEndsMs = weekEnds * minute,
                opensLaterInMs = approved?.let { it * minute },
            ).withHoursAfterRest(now)

            fun limitOpens(at: Int) = !(dayUsed && at < dayEnds) && !(weekUsed && at < weekEnds) && at >= breakEnds &&
                caps.none { it.leftMs <= 0 && at * minute < it.endsAt } &&
                (schedule == null || schedule.allows(now.plusMinutes(at.toLong())) || (extra > 0 && at < dayEnds))
            fun opens(at: Int) = limitOpens(at) || (approved != null && at in approved until approved + approvedMinutes)

            assertEquals("seed $seed: rests now", !opens(0), budget.exhausted)
            if (opens(0)) return@repeat
            resting++
            val expected = (5..15 * dayMinutes step 5).firstOrNull(::opens)
            val answer = budget.wakesInMs
            if (expected == null) assertEquals("seed $seed: never opens", null, answer)
            else assertTrue("seed $seed: $answer, not ${expected * minute}", answer != null && answer in (expected - 1) * minute..expected * minute)
        }
        assertTrue("enough of them rest: $resting", resting > 1_000)
    }
}

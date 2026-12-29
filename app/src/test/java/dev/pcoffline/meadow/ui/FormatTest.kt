package dev.pcoffline.meadow.ui

import android.app.Application
import android.content.res.Resources
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.InviteLinks
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.ProfileRepository
import dev.pcoffline.meadow.data.TimeCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** Words and numbers people read: durations, limits, request summaries, invite links, exports. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FormatTest {
    private val res: Resources = ApplicationProvider.getApplicationContext<Application>().resources

    @Test
    fun `a time follows the phone's 24-hour setting, not only its language`() {
        val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
        val before = Settings.System.getString(resolver, Settings.System.TIME_12_24)
        val language = Locale.getDefault()
        PhoneClock.follow(ApplicationProvider.getApplicationContext())
        // Monday, 09:00.
        val now = ZonedDateTime.of(2026, 1, 5, 9, 0, 0, 0, ZoneId.of("UTC"))
        try {
            Settings.System.putString(resolver, Settings.System.TIME_12_24, "24")
            assertEquals("18:05", clockText(18 * 60 + 5))
            assertEquals("18:00", opensAtText(9 * 60 * 60_000L, now))
            Settings.System.putString(resolver, Settings.System.TIME_12_24, "12")
            assertEquals("6:05 PM", clockText(18 * 60 + 5).replace('\u202F', ' '))
            assertEquals("6:00 PM", opensAtText(9 * 60 * 60_000L, now).replace('\u202F', ' '))
            // Never set: the language decides.
            Settings.System.putString(resolver, Settings.System.TIME_12_24, null)
            Locale.setDefault(Locale.UK)
            assertEquals("18:05", clockText(18 * 60 + 5))
            Locale.setDefault(Locale.US)
            assertEquals("6:05 PM", clockText(18 * 60 + 5).replace('\u202F', ' '))
        } finally {
            Locale.setDefault(language)
            Settings.System.putString(resolver, Settings.System.TIME_12_24, before)
        }
    }

    @Test
    fun `durations read naturally`() {
        assertEquals("0m", res.minutesText(0))
        assertEquals("0m", res.minutesText(-5))
        assertEquals("45m", res.minutesText(45))
        assertEquals("2h", res.minutesText(120))
        assertEquals("1h 30m", res.minutesText(90))
        assertEquals("<1m", res.durationText(20_000))
        assertEquals("0m", res.durationText(0))
        assertEquals("1m", res.durationText(119_000))
        // Past a day, minutes are noise: days and hours.
        assertEquals("23h 59m", res.durationText(1439 * 60_000L))
        assertEquals("1d", res.durationText(24 * 3_600_000L))
        assertEquals("49d 4h", res.durationText((1180 * 60 + 55) * 60_000L))
    }

    @Test
    fun `limits describe days and weeks`() {
        assertEquals(res.getString(dev.pcoffline.meadow.R.string.limit_none), res.limitText(0, 0))
        assertEquals(true, res.limitText(30, 0).contains("30m"))
        assertEquals(true, res.limitText(0, 180).contains("3h"))
        res.limitText(30, 180).let { assertEquals(true, "30m" in it && "3h" in it) }
    }

    @Test
    fun `limits describe days with their own limit and caps within hours`() {
        val limit = AppLimit(
            "pkg", "App", 30, 0,
            dayMinutes = mapOf(7 to 120, 6 to 120, 3 to 0),
            caps = listOf(TimeCap(listOf(1, 2, 3, 4, 5), 600, 960, 20)),
        )
        val text = res.limitText(limit)
        assertEquals(text, true, text.startsWith("30m a day, no limit on Wed, 2h at weekends, up to 20m "))
        assertEquals(text, true, text.endsWith(" on weekdays"))
        assertEquals("every day", res.daysText((1..7).toList()))
        assertEquals("on Mon, Thu", res.daysText(listOf(4, 1, 1)))
        assertEquals("at weekends", res.daysText(listOf(7, 6)))
        // Only a cap still reads as a limit.
        assertEquals(true, res.limitText(AppLimit("pkg", "App", 0, 0, caps = limit.caps)).startsWith("up to 20m"))
    }

    private fun request(type: RequestType, minutes: Int = 0, app: String? = "Instagram") = LimitRequest(
        "r", "me", "Robin", type, "pkg", app, minutes, 30, 0, "", RequestStatus.PENDING, emptyList(), null, null, "2026-10-12", 0L,
    )

    @Test
    fun `requests are summed up in one phrase`() {
        assertEquals(true, res.requestSummary(request(RequestType.EXTRA_TIME, 15)).let { "15" in it && "Instagram" in it })
        assertEquals(true, res.requestSummary(request(RequestType.EXTRA_TIME, 1)).contains("1"))
        assertEquals(true, res.requestSummary(request(RequestType.CHANGE_LIMIT)).let { "Instagram" in it && "30m" in it })
        assertEquals(true, res.requestSummary(request(RequestType.REMOVE_LIMIT)).contains("Instagram"))
        assertEquals(true, res.requestSummary(request(RequestType.REMOVE_LIMIT, app = null)).isNotBlank())
        assertEquals(true, res.requestSummary(request(RequestType.DISABLE_STRICT_MODE)).isNotBlank())
    }

    @Test
    fun `extra time says what it is for, by why the app rested (#254)`() {
        fun ask(vararg reasons: RestReason, from: Int? = null, to: Int? = null) =
            res.requestSummary(request(RequestType.EXTRA_TIME, 15).copy(appName = "YouTube", reasons = reasons.toList(), capFrom = from, capTo = to))
        assertEquals("15m more today on YouTube", ask(RestReason.DAY))
        assertEquals("15m more this week on YouTube", ask(RestReason.WEEK, RestReason.DAY))
        assertEquals("YouTube open for 15m outside its hours", ask(RestReason.HOURS))
        assertEquals("15m more in the ${clockText(840)}–${clockText(1080)} cap on YouTube", ask(RestReason.CAP, from = 840, to = 1080))
        assertEquals("15m more in a cap on YouTube", ask(RestReason.CAP))
        assertEquals("15m more in a cap on YouTube", ask(RestReason.CAP, from = 840))
        assertEquals("an end to a break on YouTube, for 15m", ask(RestReason.BREAK))
        // Older requests name no reason.
        assertEquals("15 more minutes on YouTube", ask())
    }

    @Test
    fun `invite links are recognised in both forms and nothing else`() {
        val token = "AbCdEfGh12345678"
        assertEquals(token, InviteLinks.tokenFrom(Uri.parse("https://meadow-demo.web.app/i/$token")))
        assertEquals(token, InviteLinks.tokenFrom(Uri.parse("meadow://invite/$token")))
        assertNull(InviteLinks.tokenFrom(null))
        assertNull(InviteLinks.tokenFrom(Uri.parse("https://meadow-demo.web.app/x/$token")))
        assertNull(InviteLinks.tokenFrom(Uri.parse("https://meadow-demo.web.app/i/$token/extra")))
        assertNull(InviteLinks.tokenFrom(Uri.parse("http://meadow-demo.web.app/i/$token")))
        assertNull(InviteLinks.tokenFrom(Uri.parse("meadow://other/$token")))
        assertNull(InviteLinks.tokenFrom(Uri.parse("https://meadow-demo.web.app/i/short")))
        assertNull(InviteLinks.tokenFrom(Uri.parse("https://meadow-demo.web.app/i/AbCdEfGh1234567!")))
    }

    @Test
    fun `counts agree with their nouns`() {
        assertEquals("No record for 1 day", res.getQuantityString(R.plurals.stats_missing_days, 1, 1))
        assertEquals("No record for 4 days", res.getQuantityString(R.plurals.stats_missing_days, 4, 4))
        assertEquals(true, res.getQuantityString(R.plurals.emergency_dialog_used_up, 1, 1).contains("your 1 emergency unlock for"))
        assertEquals(true, res.getQuantityString(R.plurals.emergency_dialog_used_up, 3, 3).contains("all 3 emergency unlocks"))
        assertEquals("Answer 1 request to see how you answer.", res.getQuantityString(R.plurals.bee_stats_leniency_unknown, 1, 1))
        assertEquals("2 of 3 left", res.getQuantityString(R.plurals.settings_emergency_left, 2, 2, 3))
        assertEquals("1 of 4 ready", res.getQuantityString(R.plurals.setup_progress, 1, 1, 4))
    }

    @Test
    fun `exports turn backend values into plain JSON`() {
        val json = ProfileRepository.toJson(mapOf("name" to "Robin", "n" to 3L, "ok" to true, "none" to null, "list" to listOf(1, "a")))
        assertEquals("""{"name":"Robin","n":3,"ok":true,"none":null,"list":[1,"a"]}""", json.toString())
    }

    @Test
    fun `a limit's breaks come last in its words, and in a change request's (#215)`() {
        val limit = AppLimit("pkg", "App", 30, 0, breaks = dev.pcoffline.meadow.data.Breaks(30, 60))
        assertEquals("30m a day, a break after 30m, for 1h", res.limitText(limit))
        assertEquals("a break after 45m, for 1h 30m", res.limitText(0, 0, breaks = dev.pcoffline.meadow.data.Breaks(45, 90)))
    }

    @Test
    fun `a time to come says its day and its hours`() {
        val wednesday = java.time.LocalDate.of(2026, 10, 14)
        val open = dev.pcoffline.meadow.data.OpenTime("2026-10-14", 23 * 60, 120)
        val hours = "${clockText(23 * 60)}\u2060–\u200B${clockText(60)}".replace(' ', '\u00A0')
        assertEquals("Wed $hours", res.openTimeText(open, today = wednesday.minusDays(1)))
        assertEquals("today $hours", res.openTimeText(open, today = wednesday))
        val request = request(RequestType.OPEN_LATER, 120).copy(open = open)
        assertEquals("Instagram open Wed $hours", res.requestSummary(request, today = wednesday.minusDays(1)))
    }
}

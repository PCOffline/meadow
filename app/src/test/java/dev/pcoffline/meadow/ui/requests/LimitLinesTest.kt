package dev.pcoffline.meadow.ui.requests

import android.app.Application
import android.content.res.Resources
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.limits.WeekMarks
import dev.pcoffline.meadow.ui.limits.legendItems
import dev.pcoffline.meadow.ui.limits.weekMarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** The rows of a limit in a request, and what a change does to each of them. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "en")
class LimitLinesTest {
    private val res: Resources = ApplicationProvider.getApplicationContext<Application>().resources

    init {
        Locale.setDefault(Locale.UK)
    }

    private val tenToFour = TimeWindow(600, 960)
    private val base = AppLimit("com.insta", "Instagram", 30, 180, schedule = Schedule.everyDay(tenToFour))

    /** label | change | was → value */
    private fun rows(new: AppLimit, old: AppLimit?) =
        res.limitLines(new, old).map { "${it.label} | ${it.change} | ${it.was?.let { w -> "$w → " }.orEmpty()}${it.value}" }

    @Test
    fun `without the old limit, each part shows as it is`() {
        assertEquals(
            listOf("Daily | SAME | 30m", "Weekly | SAME | 3h", "Hours | SAME | 10:00–16:00"),
            rows(base, null),
        )
    }

    @Test
    fun `a changed part shows what it was, and a part that stays shows once`() {
        val new = base.copy(dailyMinutes = 45)
        assertEquals(
            listOf("Daily | CHANGED | 30m → 45m", "Weekly | SAME | 3h", "Hours | SAME | 10:00–16:00"),
            rows(new, base),
        )
        val line = res.limitLines(new, base).first()
        assertEquals("Daily: from 30m to 45m", line.description)
        assertEquals("Weekly: 3h, no change", res.limitLines(new, base)[1].description)
    }

    @Test
    fun `a part turned off or on says no limit`() {
        assertEquals(listOf("Daily | CHANGED | 30m → No limit"), rows(AppLimit("a", "A", 0, 0, caps = listOf(cap)), AppLimit("a", "A", 30, 0, caps = listOf(cap))).take(1))
        assertEquals(listOf("Weekly | CHANGED | No limit → 3h"), rows(base, base.copy(weeklyMinutes = 0)).filter { it.startsWith("Weekly") })
    }

    @Test
    fun `hours by weekday show only the days that change, and the rest share one row`() {
        val old = base.copy(schedule = Schedule((1..7).associateWith { if (it == 7) emptyList() else listOf(tenToFour) }))
        val new = base.copy(schedule = Schedule((1..7).associateWith { if (it == 6) listOf(TimeWindow(600, 1200)) else if (it == 7) listOf(TimeWindow.ALL_DAY) else listOf(tenToFour) }))
        assertEquals(
            listOf(
                "Hours, Mon–Fri | SAME | 10:00–16:00",
                "Hours, Sat | CHANGED | 10:00–16:00 → 10:00–20:00",
                "Hours, Sun | CHANGED | Not allowed → All day",
            ),
            rows(new, old).filter { it.startsWith("Hours") },
        )
    }

    @Test
    fun `hours that start or stop show as all day on the other side`() {
        assertEquals(listOf("Hours | CHANGED | 10:00–16:00 → All day"), rows(base.copy(schedule = null), base).filter { it.startsWith("Hours") })
        assertEquals(emptyList<String>(), rows(base.copy(schedule = null), base.copy(schedule = null)).filter { it.startsWith("Hours") })
    }

    @Test
    fun `days with their own daily limit show by day`() {
        val old = base.copy(dayMinutes = mapOf(6 to 60, 7 to 60))
        val new = base.copy(dayMinutes = mapOf(6 to 120, 7 to 60))
        assertEquals(
            listOf("Daily, Sat | CHANGED | 1h → 2h", "Daily, Sun | SAME | 1h"),
            rows(new, old).filter { it.startsWith("Daily,") },
        )
    }

    private val cap = TimeCap(listOf(1, 2, 3, 4, 5), 1080, 1320, 30)

    @Test
    fun `a new cap and a removed one say so in words`() {
        val gone = TimeCap(listOf(7), 480, 720, 60)
        val lines = res.limitLines(base.copy(caps = listOf(cap)), base.copy(caps = listOf(gone)))
        val caps = lines.filter { it.change == LineChange.ADDED || it.change == LineChange.REMOVED }
        assertEquals(listOf(LineChange.ADDED, LineChange.REMOVED), caps.map { it.change })
        assertEquals("New cap: up to 30m 18:00–22:00 on weekdays", caps[0].description)
        assertEquals("Removed cap: up to 1h 08:00–12:00 on Sun", caps[1].description)
        assertEquals(LineChange.SAME, res.limitLines(base.copy(caps = listOf(cap)), base.copy(caps = listOf(cap))).last().change)
    }

    @Test
    fun `hours past midnight show as hours on each day`() {
        val old = base.copy(schedule = Schedule(mapOf(5 to listOf(TimeWindow(600, 1320)), 6 to listOf(TimeWindow(360, 1320)))))
        // Fri 22:00–24:00 and Sat 00:00–02:00 are a stretch on each day: each day's row says its own hours.
        val new = base.copy(schedule = Schedule(mapOf(5 to listOf(TimeWindow(600, 1440)), 6 to listOf(TimeWindow(0, 120), TimeWindow(360, 1320)))))
        val hours = rows(new, old).filter { it.startsWith("Hours") }
        assertTrue(hours.toString(), "Hours, Fri | CHANGED | 10:00–22:00 → 10:00–00:00" in hours)
        assertTrue(hours.toString(), "Hours, Sat | CHANGED | 06:00–22:00 → 00:00–02:00, 06:00–22:00" in hours)
    }

    /** A row's tokens: struck ones as ~~x~~, bold ones as **x**. */
    private fun marked(tokens: List<Token>) = tokens.joinToString("") {
        when (it.kind) {
            TokenKind.SAME -> it.text
            TokenKind.OLD -> "~~${it.text}~~"
            TokenKind.NEW -> "**${it.text}**"
        }
    }

    private fun hours(vararg windows: TimeWindow) = base.copy(schedule = Schedule((1..5).associateWith { windows.toList() }))

    private fun hoursRow(new: AppLimit, old: AppLimit) = marked(res.limitLines(new, old).single { it.label == "Hours, Mon–Fri" }.tokens)

    @Test
    fun `a changed start strikes only the old start, and the rest stays plain (#250)`() {
        val old = hours(TimeWindow(540, 600), TimeWindow(660, 720))
        val new = hours(TimeWindow(480, 600), TimeWindow(660, 720))
        assertEquals("~~09:00~~**08:00**–10:00, 11:00–12:00", hoursRow(new, old))
        // Screen readers hear the whole change.
        assertEquals(
            "Hours, Mon–Fri: from 09:00–10:00, 11:00–12:00 to 08:00–10:00, 11:00–12:00",
            res.limitLines(new, old).single { it.label == "Hours, Mon–Fri" }.description,
        )
    }

    /** [text] on lines of [width] characters, with each break that it is given as a "|". */
    private fun breaks(text: String, width: Int) =
        AnnotatedString(text).breakWhereWide { it.length <= width }.text.replace('\u200B', '|')

    @Test
    fun `hours that fit on a line stay whole, and wider ones break after the dash, then before AM`() {
        val hours = "8:00\u202FAM–10:00\u202FAM, 6:00\u202FPM–8:00\u202FPM"
        assertEquals(hours, breaks(hours, width = 17))
        // Only the hours that are too wide break: with its comma, the first range takes 17.
        assertEquals("8:00\u202FAM–|10:00\u202FAM, 6:00\u202FPM–8:00\u202FPM", breaks(hours, width = 16))
        assertEquals("8:00\u202F|AM–|10:00\u202F|AM, 6:00\u202F|PM–|8:00\u202FPM", breaks(hours, width = 7))
        assertEquals("up to 30m 18:00–|22:00 on weekdays", breaks("up to 30m 18:00–22:00 on weekdays", width = 10))
    }

    @Test
    fun `a time that breaks keeps what is struck and bold`() {
        val text = buildAnnotatedString {
            append("10:00–")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("18:00") }
        }
        val broken = text.breakWhereWide { it.length <= 6 }
        assertEquals("10:00–\u200B18:00", broken.text)
        assertEquals(listOf("18:00"), broken.spanStyles.map { broken.text.substring(it.start, it.end) })
    }

    @Test
    fun `a changed end strikes only the old end (#250)`() {
        assertEquals("10:00–~~16:00~~**18:00**", hoursRow(hours(TimeWindow(600, 1080)), hours(tenToFour)))
    }

    @Test
    fun `an added stretch is bold with a plus, and a removed one is struck at the end (#250)`() {
        assertEquals("10:00–16:00, **+18:00–20:00**", hoursRow(hours(tenToFour, TimeWindow(1080, 1200)), hours(tenToFour)))
        assertEquals("10:00–16:00, ~~18:00–20:00~~", hoursRow(hours(tenToFour), hours(tenToFour, TimeWindow(1080, 1200))))
    }

    @Test
    fun `all day or not allowed changes as one word (#250)`() {
        val old = base.copy(schedule = Schedule(mapOf(7 to emptyList())))
        val new = base.copy(schedule = Schedule(mapOf(7 to listOf(tenToFour))))
        assertEquals("~~Not allowed~~**10:00–16:00**", marked(res.limitLines(new, old).single { it.label == "Hours, Sun" }.tokens))
        assertEquals("~~10:00–16:00~~**All day**", marked(res.limitLines(base.copy(schedule = null), base).single { it.label == "Hours" }.tokens))
    }

    @Test
    fun `a changed part that is not hours strikes the old value, and a part that stays has no tokens (#250)`() {
        val lines = res.limitLines(base.copy(dailyMinutes = 45), base)
        assertEquals("~~30m~~**45m**", marked(lines.single { it.label == "Daily" }.tokens))
        assertTrue(lines.single { it.label == "Weekly" }.tokens.isEmpty())
        assertEquals(listOf(LinePart.DAILY, LinePart.WEEKLY), lines.take(2).map { it.part })
    }

    @Test
    fun `the week marks the time added and removed on each day, and the days that change (#250)`() {
        val old = hours(TimeWindow(540, 600))
        val new = hours(TimeWindow(480, 570))
        val marks = weekMarks(old, new)
        assertEquals((1..5).associateWith { listOf(480 until 540) }, marks.added)
        assertEquals((1..5).associateWith { listOf(570 until 600) }, marks.removed)
        assertEquals((1..5).toSet(), marks.changedDays)
        assertTrue(marks.newCaps.isEmpty())
        // No change: no marks.
        assertEquals(WeekMarks(emptyMap(), emptyMap(), emptyList(), emptySet()), weekMarks(old, old))
    }

    @Test
    fun `a new cap past midnight changes its day and the next, and a removed cap changes its days (#250)`() {
        val late = TimeCap(listOf(5), 1320, 1500, 30)
        val gone = TimeCap(listOf(2), 600, 720, 30)
        val marks = weekMarks(base.copy(caps = listOf(gone)), base.copy(caps = listOf(late)))
        assertEquals(listOf(late), marks.newCaps)
        assertEquals(setOf(2, 5, 6), marks.changedDays)
        assertTrue(marks.added.isEmpty() && marks.removed.isEmpty())
    }

    @Test
    fun `the legend names new time and new caps as one item, Added (#250)`() {
        val cap = TimeCap(listOf(5), 1320, 1500, 30)
        assertEquals(listOf(R.string.week_legend_added), legendItems(weekMarks(base, base.copy(caps = listOf(cap)))))
        val both = weekMarks(hours(TimeWindow(540, 600)), hours(TimeWindow(480, 570)).copy(caps = listOf(cap)))
        assertEquals(listOf(R.string.week_legend_added, R.string.week_legend_removed), legendItems(both))
        assertEquals(emptyList<Int>(), legendItems(weekMarks(base, base)))
    }

    @Test
    fun `breaks have a row of their own, on, off or changed (#215)`() {
        val breaks = base.copy(breaks = Breaks(30, 60))
        assertEquals("Breaks | SAME | After 30m, for 1h", rows(breaks, null).last())
        assertEquals("Breaks | CHANGED | After 30m, for 1h → After 45m, for 1h", rows(breaks.copy(breaks = Breaks(45, 60)), breaks).last())
        assertEquals("Breaks | CHANGED | After 30m, for 1h → Off", rows(base, breaks).last())
        assertEquals("Breaks | CHANGED | Off → After 30m, for 1h", rows(breaks, base).last())
        assertEquals(LinePart.BREAKS, res.limitLines(breaks, null).last().part)
        // No breaks on either side: no row.
        assertEquals(false, rows(base, base).any { it.startsWith("Breaks") })
    }
}

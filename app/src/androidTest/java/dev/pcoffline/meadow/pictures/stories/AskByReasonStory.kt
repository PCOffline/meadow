package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.Grant
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.enforcement.RestState
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Test

/**
 * Ask for more by reason (#254): each reason that rests an app has its own ask, its own words for
 * the Bumblebee, and a yes that says what it gives.
 */
class AskByReasonStory : Story("Ask for more by why the app rests") {
    private enum class Where { REST, REQUESTS, LARGE_TEXT }

    private var where by mutableStateOf(Where.REST)
    private var rest by mutableStateOf(RestState())
    private var shown by mutableIntStateOf(0)
    private val pkg = "demo.youtube"
    private val minute = 60_000L
    private val cap = TimeCap((1..7).toList(), 14 * 60, 18 * 60, 30)
    private val limit = AppLimit(pkg, "YouTube", 60, 300, caps = listOf(cap), breaks = Breaks(45, 30))

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun inDialog(id: Int) = compose.onNode(hasText(text(id)) and hasAnyAncestor(isDialog()))

    @Test
    fun story() {
        // Times to come count from the real clock; the screens say them from the story's clock.
        val now = System.currentTimeMillis()
        // The story's clock says 09:41 (Device.now): the cap ends at 18:00, that much later. The
        // captions name no time: the phone says it in its own clock style.
        val untilCapEnds = (18 * 60 - (9 * 60 + 41)) * minute
        val day = 5 * 60 * minute
        val week = 50 * 60 * minute
        fun budget(usedToday: Long, usedWeek: Long, more: AppBudget.() -> AppBudget = { this }) =
            AppBudget(limit, usedToday, usedWeek, 0, 0, untilDayEndsMs = day, untilWeekEndsMs = week, capRemainingMs = 10 * minute, untilCapEndsMs = untilCapEnds, cap = cap)
                .more()
        fun resting(budget: AppBudget) = DemoGarden.rest.copy(appName = "YouTube", budget = budget)
        val byReason = mapOf(
            RestReason.DAY to budget(60 * minute, 200 * minute),
            RestReason.WEEK to budget(20 * minute, 300 * minute),
            RestReason.HOURS to budget(0, 100 * minute) { copy(outsideHours = true, untilScheduleChangeMs = 2 * 60 * minute) },
            RestReason.CAP to budget(40 * minute, 140 * minute) { copy(capRemainingMs = 0) },
            RestReason.BREAK to budget(45 * minute, 145 * minute) { copy(breakLeftMs = 0, breakUntilMillis = now + 30 * minute) },
        )
        val asks = byReason.keys.mapIndexed { i, reason ->
            DemoGarden.askFromAna.copy(
                id = "r${i + 10}", packageName = pkg, appName = "YouTube", minutes = 15, message = "",
                reasons = listOf(reason), capFrom = cap.from.takeIf { reason == RestReason.CAP }, capTo = cap.to.takeIf { reason == RestReason.CAP },
            )
        }
        val limits = AppGraph.store.limits.value
        AppGraph.store.setLimits(listOf(limit))
        try {
            rest = resting(byReason.getValue(RestReason.DAY))
            show(firstCaption = "YouTube used its 1h for today. The ask is for more time today.") {
                Box(Modifier.statusBarsPadding()) {
                    when (where) {
                        // Keyed, so that each rest opens fresh, with no dialog left open.
                        Where.REST -> key(shown) { RestContent(pkg, rest) }
                        Where.REQUESTS -> Column(
                            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) { asks.forEach { RequestCard(it, DemoGarden.robin.uid) } }
                        Where.LARGE_TEXT -> {
                            val density = LocalDensity.current
                            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * 1.5f)) {
                                RequestCard(asks.single { it.capFrom != null }.copy(capFrom = 22 * 60, capTo = 23 * 60), DemoGarden.robin.uid, Modifier.padding(20.dp))
                            }
                        }
                    }
                }
            }
            step("Tap it: the ask is titled More time today.") { compose.onNodeWithText(text(R.string.rest_ask_day)).performScrollTo().performClick() }
            val captions = mapOf(
                RestReason.WEEK to "The week's 5h are used: Ask for more time this week.",
                RestReason.HOURS to "Outside its hours: Ask to open it now.",
                RestReason.CAP to "The afternoon cap is used: Ask for more in this cap.",
                RestReason.BREAK to "On a break: Ask to end the break.",
            )
            val buttons = mapOf(
                RestReason.WEEK to R.string.rest_ask_week, RestReason.HOURS to R.string.rest_ask_hours,
                RestReason.CAP to R.string.rest_ask_cap, RestReason.BREAK to R.string.rest_ask_break,
            )
            val titles = mapOf(
                RestReason.WEEK to R.string.ask_title_week, RestReason.HOURS to R.string.ask_title_hours,
                RestReason.CAP to R.string.ask_title_cap, RestReason.BREAK to R.string.ask_title_break,
            )
            for ((reason, caption) in captions) {
                step(caption) {
                    compose.runOnIdle {
                        rest = resting(byReason.getValue(reason))
                        shown++
                    }
                    compose.onNodeWithText(text(buttons.getValue(reason))).performScrollTo()
                }
                step("Its ask says the same: ${text(titles.getValue(reason))}.") {
                    compose.onNodeWithText(text(buttons.getValue(reason))).performClick()
                    inDialog(titles.getValue(reason)).assertExists()
                }
            }
            step("Today and the week both used: the week ends last, so the ask is for the week. A yes covers both.") {
                compose.runOnIdle {
                    rest = resting(budget(60 * minute, 300 * minute))
                    shown++
                }
                compose.onNodeWithText(text(R.string.rest_ask_week)).performScrollTo()
            }
            step("On the Bumblebee's phone, each request says what it is for.") { compose.runOnIdle { where = Where.REQUESTS } }
            step("In large text, a cap's hours too long for a line break after the dash, and each time stays whole.") {
                compose.runOnIdle { where = Where.LARGE_TEXT }
            }
            val open = budget(60 * minute, 300 * minute) { copy(bonusTodayMinutes = 15, bonusWeekMinutes = 15, capRemainingMs = null, untilCapEndsMs = null) }
            fun yes(reason: RestReason, budget: AppBudget = open) =
                resting(budget).copy(grant = Grant("g", pkg, 15, "", now, listOf(reason)))
            step("A yes to more time this week: You have 15m more this week.") {
                compose.runOnIdle {
                    where = Where.REST
                    rest = yes(RestReason.WEEK)
                    shown++
                }
            }
            step("A yes outside the hours: YouTube is open for 15m.") {
                compose.runOnIdle {
                    rest = yes(RestReason.HOURS, budget(0, 100 * minute) { copy(outsideHours = true, untilScheduleChangeMs = 2 * 60 * minute, outsideHoursAllowanceMs = 15 * minute, capRemainingMs = null) })
                    shown++
                }
            }
            step("A yes in the cap: You have 15m more until the cap ends.") {
                compose.runOnIdle {
                    rest = yes(RestReason.CAP, budget(40 * minute, 140 * minute) { copy(capRemainingMs = 15 * minute) })
                    shown++
                }
            }
        } finally {
            AppGraph.store.setLimits(limits)
        }
    }
}

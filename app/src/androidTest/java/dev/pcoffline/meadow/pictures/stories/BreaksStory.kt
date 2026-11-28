package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.enforcement.AppBudget
import dev.pcoffline.meadow.enforcement.RestContent
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.home.GardenContent
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Test

/** Breaks (#215): turn them on, set the two amounts, and see the garden, the rest screen and a request. */
class BreaksStory : Story("Take a break after some use in a row") {
    private enum class Where { EDITOR, GARDEN, REST, REQUEST }

    private var where by mutableStateOf(Where.EDITOR)
    private val pkg = "demo.instagram"
    private val minute = 60_000L
    private val limit = AppLimit(pkg, "Instagram", 45, 0)
    private val withBreaks = limit.copy(breaks = Breaks(20, 60))

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun field(label: Int, value: String) = compose.onNodeWithContentDescription("${text(label)} $value")
    private fun key(k: String) = compose.onNode(hasText(k) and hasAnyAncestor(isDialog())).performClick()

    @Test
    fun story() {
        // Times to come count from the real clock; the screens say them from the story's clock.
        val now = System.currentTimeMillis()
        val garden = DemoGarden.garden.let { g ->
            g.copy(budgets = g.budgets.map { if (it.limit.packageName == pkg) it.copy(limit = withBreaks, breakLeftMs = 8 * minute, useStartedAt = now - 12 * minute) else it })
        }
        val resting = AppBudget(withBreaks, 20 * minute, 20 * minute, 0, 0, breakLeftMs = 0, breakUntilMillis = now + 60 * minute)
        val ask = DemoGarden.askFromAna.copy(
            id = "r6", type = RequestType.CHANGE_LIMIT, packageName = pkg, appName = "Instagram", minutes = 0,
            dailyMinutes = 45, weeklyMinutes = 0, breaks = Breaks(20, 30), message = "", previous = withBreaks,
        )
        show(firstCaption = "Instagram's limit: 45m a day.") {
            Box(Modifier.statusBarsPadding()) {
                when (where) {
                    Where.EDITOR -> Column {
                        BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                        LimitEditor(pkg, LimitEditorState(existing = limit, appName = "Instagram", bumblebeeCount = 1, loaded = true), onDone = {})
                    }
                    Where.GARDEN -> GardenContent(DemoGarden.robin, garden)
                    Where.REST -> RestContent(pkg, DemoGarden.rest.copy(appName = "Instagram", budget = resting))
                    Where.REQUEST -> Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                        RequestCard(ask, DemoGarden.robin.uid)
                    }
                }
            }
        }
        val switch = compose.onNode(isToggleable() and hasText(text(R.string.breaks_title)))
        step("Under Your week, Breaks is off.") { switch.performScrollTo() }
        step("Turn it on: a break after 30m, for 1h.") { switch.performClick() }
        step("Tap Take a break after: the keypad opens.") { field(R.string.breaks_after, "30m").performScrollTo().performClick() }
        step("Type 2, 0: 20m.") { listOf("2", "0").forEach(::key) }
        step("OK: a break after 20m.") { compose.onNodeWithText(text(R.string.action_ok)).performClick() }
        step("Rest for under 6m isn't a break: OK is off, and a line says why.") {
            field(R.string.breaks_rest, "1h").performScrollTo().performClick()
            key("5")
        }
        step("Cancel keeps 1h.") { compose.onNodeWithText(text(R.string.action_cancel)).performClick() }
        step("In the garden, Instagram counts down to its break while in use.") {
            compose.runOnIdle { where = Where.GARDEN }
            compose.onNodeWithText(text(R.string.garden_tile_until_break, "8m")).performScrollTo()
        }
        step("At 20m in a row, Instagram rests. The screen says when it opens again.") { compose.runOnIdle { where = Where.REST } }
        step("A shorter break asks a Bumblebee. The request has a Breaks row.") {
            compose.runOnIdle { where = Where.REQUEST }
            compose.onNodeWithContentDescription(text(R.string.limit_line_changed_description, text(R.string.limit_line_breaks), "After 20m, for 1h", "After 20m, for 30m"))
                .performScrollTo()
        }
    }
}

package dev.pcoffline.meadow.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.data.RestReason
import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** A request to change a limit shows the whole limit, and what changes in it. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class RequestChangesTest : ScreenTest() {
    init {
        Locale.setDefault(Locale.UK)
    }

    private val pkg = "com.instagram.android"
    private val gone = TimeCap(listOf(7), 480, 720, 60)
    private val added = TimeCap(listOf(1, 2, 3, 4, 5), 1080, 1320, 30)

    private fun change(previous: AppLimit?) = LimitRequest(
        id = "r1", requesterId = "robin", requesterName = "Robin", type = RequestType.CHANGE_LIMIT,
        packageName = pkg, appName = "Instagram", minutes = 0, dailyMinutes = 45, weeklyMinutes = 180,
        message = "", status = RequestStatus.PENDING, approverIds = listOf("bee"), decidedByName = null,
        decisionNote = null, dayKey = "2026-11-27", createdAtMillis = System.currentTimeMillis(),
        caps = listOf(added), previous = previous,
    )

    private val before = AppLimit(pkg, "Instagram", 30, 180, caps = listOf(gone))

    private fun hasClickLabel(label: String) = SemanticsMatcher("click label $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun `a Bumblebee sees each part, with what changes said in words`() {
        show { RequestCard(change(before), myUid = "bee") }
        compose.onNodeWithText("A new limit for Instagram").assertExists()
        compose.onNodeWithContentDescription("Daily: from 30m to 45m").assertExists()
        // The weekly limit stays: it folds into one line, which opens its row.
        compose.onNodeWithText("Stays the same: Weekly").performClick()
        compose.onNodeWithContentDescription("Weekly: 3h, no change").assertExists()
        compose.onNodeWithContentDescription("New cap: up to 30m 18:00–22:00 on weekdays").assertExists()
        compose.onNodeWithContentDescription("Removed cap: up to 1h 08:00–12:00 on Sun").assertExists()
        node(R.string.request_say_yes).assertExists()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `the parts that stay fold into one line, which a tap opens and closes (#250)`() {
        show { RequestCard(change(before), myUid = "bee") }
        compose.onAllNodesWithContentDescription("Weekly:", substring = true).assertCountEquals(0)
        compose.onNode(hasText("Stays the same: Weekly") and hasClickLabel(text(R.string.limit_line_stays_show))).performClick()
        compose.onNodeWithContentDescription("Weekly: 3h, no change").assertExists()
        assertAccessible(requireHeading = false)
        compose.onNode(hasText("Stays the same: Weekly") and hasClickLabel(text(R.string.limit_line_stays_hide))).performClick()
        compose.onAllNodesWithContentDescription("Weekly:", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the week comes first, and screen readers hear its name and each change (#250)`() {
        show { RequestCard(change(before), myUid = "bee") }
        compose.onNodeWithContentDescription(
            "The week if approved. Daily: from 30m to 45m. New cap: up to 30m 18:00–22:00 on weekdays. Removed cap: up to 1h 08:00–12:00 on Sun",
        ).assertExists()
        // The rows have no bars of the day now and new.
        compose.onAllNodes(hasText("Now")).assertCountEquals(0)
    }

    @Test
    fun `a cap's hours in the title break after the dash only on a narrow card`() {
        var width by mutableStateOf(400.dp)
        val ask = change(null).copy(
            type = RequestType.EXTRA_TIME, minutes = 15, reasons = listOf(RestReason.CAP), capFrom = 1320, capTo = 1380,
        )
        showScrolling { Box(Modifier.width(width)) { RequestCard(ask, myUid = "bee") } }
        compose.onNodeWithText("15m more in the 22:00–23:00 cap on Instagram").assertExists()
        width = 210.dp
        compose.onNodeWithText("15m more in the 22:00–\u200B23:00 cap on Instagram").assertExists()
    }

    @Test
    fun `the card in a chat shows the same rows`() {
        show { RequestCard(change(before), myUid = "bee", compact = true) }
        compose.onNodeWithContentDescription("Daily: from 30m to 45m").assertExists()
        compose.onNodeWithContentDescription("Removed cap: up to 1h 08:00–12:00 on Sun").assertExists()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `a change asked before the old limit was kept shows the new limit alone`() {
        show { RequestCard(change(null), myUid = "bee") }
        compose.onNodeWithContentDescription("Daily: 45m").assertExists()
        compose.onNodeWithContentDescription("Cap: up to 30m 18:00–22:00 on weekdays").assertExists()
        compose.onAllNodesWithContentDescription("New cap", substring = true).assertCountEquals(0)
        // With nothing to compare, nothing folds.
        compose.onAllNodes(hasText("Stays the same", substring = true)).assertCountEquals(0)
        compose.onNodeWithContentDescription(text(R.string.request_week_if_approved)).assertExists()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `my own open change shows only what changes, and Withdraw`() {
        show {
            Column {
                BackTopBar(text(R.string.limit_editor_existing), onBack = {})
                LimitEditor(
                    pkg,
                    LimitEditorState(existing = before, appName = "Instagram", bumblebeeCount = 1, pending = change(before), loaded = true),
                    onDone = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Daily: from 30m to 45m").performScrollTo().assertExists()
        // Only the rows that change: no row for the weekly limit, which stays.
        compose.onAllNodesWithContentDescription("Weekly:", substring = true).assertCountEquals(0)
        compose.onAllNodes(hasText("still waiting", substring = true)).assertCountEquals(0)
        node(R.string.request_withdraw).performScrollTo().assertExists()
        assertAccessible()
    }
}

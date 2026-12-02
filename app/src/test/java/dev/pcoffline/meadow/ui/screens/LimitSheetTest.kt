package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitCardMode
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.SharedPage
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import dev.pcoffline.meadow.ui.circle.FriendPage
import dev.pcoffline.meadow.ui.limits.LimitMenuActions
import dev.pcoffline.meadow.ui.requests.limitLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A limit shown bigger, in a sheet, from a Bumblebee's page and from a limit card in a chat (#251). */
@RunWith(AndroidJUnit4::class)
// The default screen: with a tall one, Robolectric never settles while the sheet is open.
@Config(application = Application::class)
class LimitSheetTest : ScreenTest() {
    private val robin = DemoGarden.robin
    private val maya = DemoGarden.maya

    /** Hours on weekdays, all day at weekends with a cap there, and a weekly limit. */
    private val limit = AppLimit(
        "demo.youtube", "YouTube", 60, 300,
        schedule = Schedule((1..5).associateWith { listOf(TimeWindow(480, 600), TimeWindow(1080, 1320)) }),
        caps = listOf(TimeCap(listOf(6, 7), 840, 1080, 30)),
    )

    private val copied = mutableListOf<AppLimit>()
    private val suggested = mutableListOf<Triple<String, String, AppLimit?>>()

    private fun page(vararg limits: AppLimit) = showScrolling {
        FriendPage(
            SharedPage(maya, null, null, null, limits.toList()),
            limitMenu = LimitMenuActions(onCopy = { copied += it }, onSuggest = { p, n, c -> suggested += Triple(p, n, c) }),
        )
    }

    private fun opens(name: String) = SemanticsMatcher("opens $name's limit") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == text(R.string.limit_menu_open, name)
    }

    private fun inSheet(id: Int, vararg args: Any) = compose.onNode(hasText(text(id, *args)) and hasAnyAncestor(isDialog()))

    private fun sheetOpen() = compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()

    /** Each row of [limit] in the sheet, by what a screen reader says for it. */
    private fun assertRows(limit: AppLimit) {
        val lines = app.resources.limitLines(limit, null)
        assertTrue(lines.size > 1)
        lines.forEach { compose.onNode(hasContentDescription(it.description) and hasAnyAncestor(isDialog())).assertExists() }
    }

    @Test
    fun `a tap on a Bumblebee's limit opens it in a sheet, with its week, its rows and two actions`() {
        page(limit)
        compose.onNode(opens("YouTube")).performClick()
        inSheet(R.string.limit_sheet_theirs, maya.displayName).assertExists()
        compose.onNode(hasText("YouTube") and hasAnyAncestor(isDialog())).assertExists()
        compose.onNodeWithContentDescription(text(R.string.limit_week_of, "YouTube")).assertExists()
        assertRows(limit)
        inSheet(R.string.limit_menu_suggest_change).assertExists()
        inSheet(R.string.limit_menu_copy).assertExists()
        // The sheet takes the place of the menu: its actions show only once, in the sheet.
        compose.onAllNodes(hasText(text(R.string.limit_menu_suggest_change))).assertCountEquals(1)
        assertAccessible()
    }

    @Test
    fun `Copy this limit in the sheet copies it, and closes the sheet`() {
        page(limit)
        compose.onNode(opens("YouTube")).performClick()
        inSheet(R.string.limit_menu_copy).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(limit), copied)
        assertTrue(suggested.isEmpty())
        assertTrue(!sheetOpen())
    }

    @Test
    fun `Suggest a change in the sheet suggests one for that limit, and closes the sheet`() {
        page(limit)
        compose.onNode(opens("YouTube")).performClick()
        inSheet(R.string.limit_menu_suggest_change).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(Triple("demo.youtube", "YouTube", limit)), suggested)
        assertTrue(copied.isEmpty())
        assertTrue(!sheetOpen())
    }

    @Test
    fun `a limit with no hours or caps shows its week all allowed, and its daily row`() {
        val simple = AppLimit("demo.reader", "Reader", 45, 0)
        page(limit, simple)
        compose.onNode(opens("Reader")).performClick()
        inSheet(R.string.limit_sheet_theirs, maya.displayName).assertExists()
        compose.onNodeWithContentDescription(text(R.string.limit_week_of, "Reader")).assertExists()
        app.resources.limitLines(simple, null).forEach { compose.onNode(hasContentDescription(it.description) and hasAnyAncestor(isDialog())).assertExists() }
        assertAccessible()
    }

    private fun card(from: String, mode: LimitCardMode) =
        ChatMessage("c1", from, "", MessageKind.LIMIT, null, System.currentTimeMillis(), pending = false, limit = limit, limitMode = mode)

    private fun chat(card: ChatMessage) = show {
        ChatContent(robin, DemoGarden.chat, listOf(card), requestCard = { id, _ -> Text("Request $id") }, onCopyLimit = { copied += it })
    }

    private val smallWeek = SemanticsMatcher("the card's small week") {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() == text(R.string.limit_week_of, "YouTube") &&
            it.config.getOrNull(SemanticsActions.OnClick)?.label == text(R.string.limit_week_bigger) &&
            it.config.getOrNull(SemanticsProperties.Role) == Role.Button
    }

    @Test
    fun `a shared card's small week is a button that opens the sheet, which says who shared it and copies`() {
        chat(card(maya.uid, LimitCardMode.SHARED))
        // The card keeps its own Copy.
        node(R.string.limit_menu_copy).assertExists()
        compose.onNode(smallWeek).performClick()
        inSheet(R.string.limit_sheet_shared_by, maya.displayName).assertExists()
        assertRows(limit)
        inSheet(R.string.limit_menu_suggest_change).assertDoesNotExist()
        assertAccessible(requireHeading = false)
        inSheet(R.string.limit_menu_copy).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(limit), copied)
        assertTrue(!sheetOpen())
    }

    @Test
    fun `a suggested card's sheet says who suggested it, and leaves Apply and Change to the card`() {
        chat(card(maya.uid, LimitCardMode.SUGGESTED))
        compose.onNode(smallWeek).performClick()
        inSheet(R.string.limit_sheet_suggested_by, maya.displayName).assertExists()
        inSheet(R.string.limit_menu_copy).assertDoesNotExist()
        inSheet(R.string.limit_apply).assertDoesNotExist()
        node(R.string.limit_apply).assertExists()
    }

    @Test
    fun `my own card's sheet says what I sent, with no actions`() {
        chat(card(robin.uid, LimitCardMode.SHARED))
        compose.onNode(smallWeek).performClick()
        compose.onNode(hasText(text(R.string.limit_card_shared)) and hasAnyAncestor(isDialog())).assertExists()
        inSheet(R.string.limit_menu_copy).assertDoesNotExist()
        assertRows(limit)
    }
}

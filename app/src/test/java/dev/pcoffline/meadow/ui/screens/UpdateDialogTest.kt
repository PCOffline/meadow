package dev.pcoffline.meadow.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.notifications.Notifier
import dev.pcoffline.meadow.ui.SnackbarScope
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import dev.pcoffline.meadow.ui.update.UpdateDialog
import dev.pcoffline.meadow.ui.update.UpdatePhase
import dev.pcoffline.meadow.ui.update.UpdatePromptHost
import dev.pcoffline.meadow.update.AvailableUpdate
import dev.pcoffline.meadow.update.FakeWeb
import dev.pcoffline.meadow.update.Highlight
import dev.pcoffline.meadow.update.ReleaseNotes
import dev.pcoffline.meadow.update.UpdatePrompt
import dev.pcoffline.meadow.update.Updater
import dev.pcoffline.meadow.update.Version
import dev.pcoffline.meadow.update.VersionNotes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The update pop-up: the notes, each phase of an update, and when it shows. No qualifiers: with a
 * tall phone, Robolectric never settles while a dialog is open.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class UpdateDialogTest : ScreenTest() {
    private val body = """
        <!-- for people: start -->
        ### New
        - You can now give an app a break after some use in a row. (#223)
        - Update notes say in plain words what is new and what is fixed. (#220)

        ### Fixes
        - Chats open at the latest message. (#200)

        <!-- for people: end -->

        ## Highlights

        ### You can now give an app a break after some use in a row (#223)

        <img src="https://example.com/after/stories/BreaksStory/03.png" width="300" alt="Turn it on: a break after 30m, for 1h.">

        ## All changes
    """.trimIndent()

    private val update = AvailableUpdate(Version(0, 7, 0), "", "https://example.com/meadow.apk", 1000, null, "", ReleaseNotes.parse(body))

    private val taps = mutableListOf<String>()

    @Before
    fun workManager() {
        // Remind me later schedules the reminder.
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun dialog(phase: UpdatePhase, of: AvailableUpdate = update, picture: (Highlight) -> Any? = { it.pictureUrl }) = show {
        UpdateDialog(
            of, phase,
            onUpdate = { taps += "update" }, onRemindLater = { taps += "later" }, onDismiss = { taps += "dismiss" },
            onAllow = { taps += "allow" }, onClose = { taps += "close" },
            picture = picture,
        )
    }

    // The buttons stay under the notes, outside the part that scrolls.
    private fun tap(id: Int) = node(id).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `the notes show the highlight's title, then each list without the highlight's line`() {
        dialog(UpdatePhase.Ready)
        node(R.string.notify_update_title, "0.7.0").assertExists()
        compose.onNodeWithText("You can now give an app a break after some use in a row").assertExists()
        compose.onNodeWithText("New").assertExists()
        compose.onNodeWithText("•  Update notes say in plain words what is new and what is fixed.").assertExists()
        compose.onNodeWithText("•  You can now give an app a break after some use in a row.").assertDoesNotExist()
        compose.onNodeWithText("Fixes").assertExists()
        compose.onNodeWithContentDescription("Turn it on: a break after 30m, for 1h.").assertExists()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `each missed version shows its notes under its own heading, newest first`() {
        val fixes = ReleaseNotes.parse("<!-- for people: start -->\n### Stability\n- The garden opens at once. (#7)\n<!-- for people: end -->")
        dialog(UpdatePhase.Ready, update.copy(missed = listOf(
            VersionNotes(Version(0, 6, 1), "", fixes),
            VersionNotes(Version(0, 6, 0), "• A new flower", null),
        )))
        val tops = listOf("0.7.0", "0.6.1", "0.6.0").map {
            compose.onNode(hasText(text(R.string.update_version, it)) and isHeading()).fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(tops.sorted(), tops)
        compose.onNodeWithText("You can now give an app a break after some use in a row").assertExists()
        compose.onNodeWithText("•  The garden opens at once.").assertExists()
        compose.onNodeWithText("• A new flower").assertExists()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `with one missed version, its notes have no version heading`() {
        dialog(UpdatePhase.Ready)
        node(R.string.update_version, "0.7.0").assertDoesNotExist()
    }

    @Test
    fun `a highlight with no picture shows its title alone`() {
        dialog(UpdatePhase.Ready, picture = { null })
        compose.onNodeWithText("You can now give an app a break after some use in a row").assertExists()
        compose.onNodeWithContentDescription("Turn it on: a break after 30m, for 1h.").assertDoesNotExist()
    }

    @Test
    fun `Update, Remind me later and Dismiss each do their own thing`() {
        dialog(UpdatePhase.Ready)
        tap(R.string.settings_updates_install)
        tap(R.string.update_remind_later)
        tap(R.string.update_dismiss)
        assertEquals(listOf("update", "later", "dismiss"), taps)
    }

    @Test
    fun `a release with no notable change says so, and older notes show as Settings shows them`() {
        dialog(UpdatePhase.Ready, update.copy(releaseNotes = ReleaseNotes.parse("<!-- for people: start -->\nImproved stability and performance.\n<!-- for people: end -->")))
        compose.onNodeWithText("Improved stability and performance.").assertExists()
    }

    @Test
    fun `older notes show their lines`() {
        dialog(UpdatePhase.Ready, update.copy(notes = "• A new flower", releaseNotes = null))
        compose.onNodeWithText("• A new flower").assertExists()
    }

    @Test
    fun `while it downloads, the pop-up shows how far, and Close hides it`() {
        dialog(UpdatePhase.Downloading(0.42f))
        node(R.string.settings_updates_downloading, 42).assertExists()
        node(R.string.settings_updates_install).assertDoesNotExist()
        tap(R.string.update_close)
        assertEquals(listOf("close"), taps)
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `without permission to install, the pop-up asks for it`() {
        dialog(UpdatePhase.NeedsPermission)
        node(R.string.settings_updates_allow).assertExists()
        tap(R.string.settings_updates_allow_button)
        assertEquals(listOf("allow"), taps)
    }

    @Test
    fun `a failed download says so, and offers the buttons again`() {
        dialog(UpdatePhase.Failed(text(R.string.update_failed_checksum)))
        compose.onNodeWithText("🍂 " + text(R.string.update_failed_checksum)).assertExists()
        node(R.string.settings_updates_install).assertExists()
        node(R.string.update_remind_later).assertExists()
    }

    @Test
    fun `waiting for Android, the pop-up says so`() {
        dialog(UpdatePhase.Installing)
        node(R.string.settings_updates_installing).assertExists()
        node(R.string.update_close).assertExists()
    }

    private fun release(): ByteArray = JSONArray().put(JSONObject()
        .put("tag_name", "v99.0.0")
        .put("body", body)
        .put("assets", JSONArray().put(JSONObject().put("name", "meadow.apk").put("browser_download_url", "https://example.com/meadow.apk").put("size", 1000))))
        .toString().toByteArray()

    @Test
    fun `as Meadow opens, a new version shows the pop-up once in 30 minutes, and Dismiss keeps it away`() {
        var now = 1_000_000_000L
        var calls = 0
        val updater = Updater(app, { Notifier(app, AppGraph.store) }, Updater.INSTALL_TIMEOUT_MS, FakeWeb { calls++; FakeWeb.Answer(200, release()) }::open)
        val prompt = UpdatePrompt(AppGraph.store) { now }
        var visit by mutableStateOf(0)
        show {
            // Each visit is Meadow opening again.
            androidx.compose.runtime.key(visit) { UpdatePromptHost(false, {}, updater, prompt, showOnOpen = true) }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.notify_update_title, "99.0.0"))).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, calls)
        tap(R.string.update_remind_later)
        node(R.string.notify_update_title, "99.0.0").assertDoesNotExist()

        now += UpdatePrompt.GAP_MS - 1
        compose.runOnIdle { visit++ }
        compose.waitForIdle()
        node(R.string.notify_update_title, "99.0.0").assertDoesNotExist()

        now += 1
        compose.runOnIdle { visit++ }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.notify_update_title, "99.0.0"))).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.update_dismiss)
        assertEquals("99.0.0", AppGraph.store.dismissedUpdate)

        now += 10 * UpdatePrompt.GAP_MS
        compose.runOnIdle { visit++ }
        compose.waitForIdle()
        node(R.string.notify_update_title, "99.0.0").assertDoesNotExist()
    }

    @Test
    fun `the notification opens the pop-up at once, and debug builds don't show it as they open`() {
        var calls = 0
        val updater = Updater(app, { Notifier(app, AppGraph.store) }, Updater.INSTALL_TIMEOUT_MS, FakeWeb { calls++; FakeWeb.Answer(200, release()) }::open)
        // The daily check found the release before Meadow opened.
        kotlinx.coroutines.runBlocking { updater.check() }
        assertEquals(1, calls)
        var requested by mutableStateOf(false)
        show { UpdatePromptHost(requested, { requested = false }, updater, UpdatePrompt(AppGraph.store), showOnOpen = false) }
        compose.waitForIdle()
        node(R.string.notify_update_title, "99.0.0").assertDoesNotExist()

        AppGraph.store.updatePromptShownAt = System.currentTimeMillis()
        compose.runOnIdle { requested = true }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.notify_update_title, "99.0.0"))).fetchSemanticsNodes().isNotEmpty() }
        // The notification shows the release that the check found, with no second call.
        assertEquals(1, calls)
        assertNull(AppGraph.store.dismissedUpdate)
    }

    private fun shown(what: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(what, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `turning the phone keeps the pop-up open`() {
        val updater = Updater(app, { Notifier(app, AppGraph.store) }, Updater.INSTALL_TIMEOUT_MS, FakeWeb { FakeWeb.Answer(200, release()) }::open)
        val turn = StateRestorationTester(compose)
        turn.setContent { MeadowTheme { AppBackground { UpdatePromptHost(false, {}, updater, UpdatePrompt(AppGraph.store), showOnOpen = true) } } }
        shown(text(R.string.notify_update_title, "99.0.0"))

        turn.emulateSavedInstanceStateRestore()

        node(R.string.notify_update_title, "99.0.0").assertExists()
        tap(R.string.update_remind_later)
        turn.emulateSavedInstanceStateRestore()
        node(R.string.notify_update_title, "99.0.0").assertDoesNotExist()
    }

    /** Taps the update notification, with GitHub giving [answer]. */
    private fun tapNotification(answer: FakeWeb.Answer) {
        val updater = Updater(app, { Notifier(app, AppGraph.store) }, Updater.INSTALL_TIMEOUT_MS, FakeWeb { answer }::open)
        compose.setContent { MeadowTheme { SnackbarScope { UpdatePromptHost(true, {}, updater, UpdatePrompt(AppGraph.store), showOnOpen = false) } } }
    }

    @Test
    fun `the notification says so when the check fails`() {
        tapNotification(FakeWeb.Answer(500))
        shown(text(R.string.update_failed_check))
    }

    @Test
    fun `the notification says so when the phone has the latest version already`() {
        tapNotification(FakeWeb.Answer(200, "[]".toByteArray()))
        shown(text(R.string.settings_updates_current))
    }
}

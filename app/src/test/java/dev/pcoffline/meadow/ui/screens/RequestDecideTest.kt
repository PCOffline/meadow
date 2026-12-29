package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.ui.components.ErrorNote
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.requests.LocalSentAnswers
import dev.pcoffline.meadow.ui.requests.RequestCard
import dev.pcoffline.meadow.ui.requests.SentAnswers
import dev.pcoffline.meadow.ui.requests.SentAnswersHost
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A Bumblebee answers a request: yes with less time, or no with a note. On the default screen:
 * with a tall phone's qualifiers, Robolectric never settles with these dialogs open.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RequestDecideTest : ScreenTest() {
    private fun request() = LimitRequest(
        id = "r1", requesterId = "sam", requesterName = "Sam", type = RequestType.EXTRA_TIME,
        packageName = "com.instagram.android", appName = "Instagram", minutes = 30, dailyMinutes = 0, weeklyMinutes = 0,
        message = "Finishing a message to my sister", status = RequestStatus.PENDING, approverIds = listOf("bee", "robin"),
        decidedByName = null, decisionNote = null, dayKey = "2026-10-13", createdAtMillis = System.currentTimeMillis() - 60_000, usedMinutes = 29, allowedMinutes = 30,
    )

    private fun inDialog(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    /** The card with what the app's root has: a holder for the answers, and their host. */
    private fun showCard(answers: SentAnswers, card: @Composable () -> Unit) = show {
        CompositionLocalProvider(LocalSentAnswers provides answers) {
            card()
            SentAnswersHost(answers)
        }
    }

    private fun waitForError() = compose.waitUntil(5_000) {
        compose.onAllNodes(hasText("🍂", substring = true) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
    }

    private fun approve() = inDialog(text(R.string.request_say_yes)).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `answering opens a dialog with less time to give, and a failed answer says so`() {
        showCard(SentAnswers()) { RequestCard(request(), myUid = "bee") }
        assertAccessible(requireHeading = false)
        node(R.string.request_say_yes).performSemanticsAction(SemanticsActions.OnClick)
        inDialog(text(R.string.request_decide_yes_title, "Sam")).assertExists()
        inDialog(app.resources.minutesText(15)).performSemanticsAction(SemanticsActions.OnClick)
        inDialog(text(R.string.action_back)).performSemanticsAction(SemanticsActions.OnClick)
        inDialog(text(R.string.request_decide_yes_title, "Sam")).assertDoesNotExist()

        node(R.string.request_not_today).performSemanticsAction(SemanticsActions.OnClick)
        inDialog(text(R.string.request_decide_no_title)).assertExists()
        // These tests have no backend, so sending fails, and the dialog comes back and says so.
        inDialog(text(R.string.action_send)).performSemanticsAction(SemanticsActions.OnClick)
        waitForError()
        inDialog(text(R.string.request_decide_no_title)).assertExists()
        inDialog(text(R.string.action_back)).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun `a change to a limit is answered without a choice of time`() {
        show { RequestCard(request().copy(type = RequestType.CHANGE_LIMIT, minutes = 0, dailyMinutes = 20, usedMinutes = null), myUid = "bee") }
        node(R.string.request_say_yes).performSemanticsAction(SemanticsActions.OnClick)
        inDialog(text(R.string.request_decide_less)).assertDoesNotExist()
        inDialog(text(R.string.action_back)).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun `an answer goes in the background, and a failed one comes back with its note and time`() {
        val sent = mutableListOf<Pair<String, Int?>>()
        var reply = CompletableDeferred<Unit>()
        showCard(SentAnswers { reply.await(); sent += it.note to it.minutes }) { RequestCard(request(), myUid = "bee") }
        node(R.string.request_say_yes).performSemanticsAction(SemanticsActions.OnClick)
        inDialog(app.resources.minutesText(15)).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasSetTextAction()).performTextInput("Enjoy")
        approve()
        // Closed before the server answers. The card takes no second answer in the meantime.
        compose.onNode(isDialog()).assertDoesNotExist()
        node(R.string.request_say_yes).assertIsNotEnabled()
        node(R.string.request_not_today).assertIsNotEnabled()

        reply.completeExceptionally(IllegalStateException("no connection"))
        waitForError()
        compose.onNode(hasSetTextAction()).assertTextContains("Enjoy")

        reply = CompletableDeferred(Unit)
        approve()
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("Enjoy" to 15), sent)
        compose.onNode(isDialog()).assertDoesNotExist()
        node(R.string.request_say_yes).assertIsEnabled()
    }

    @Test
    fun `an answer that fails after its card has gone still comes back`() {
        val reply = CompletableDeferred<Unit>()
        var onScreen by mutableStateOf(true)
        showCard(SentAnswers { reply.await() }) { if (onScreen) RequestCard(request(), myUid = "bee") }
        node(R.string.request_say_yes).performSemanticsAction(SemanticsActions.OnClick)
        approve()
        onScreen = false
        compose.waitForIdle()
        compose.onNode(isDialog()).assertDoesNotExist()

        reply.completeExceptionally(IllegalStateException("no connection"))
        waitForError()
        inDialog(text(R.string.request_decide_yes_title, "Sam")).assertExists()
    }

    @Test
    fun `a failed answer goes away when another Bumblebee answers`() {
        var shown by mutableStateOf(request())
        showCard(SentAnswers { error("no connection") }) { RequestCard(shown, myUid = "bee") }
        node(R.string.request_say_yes).performSemanticsAction(SemanticsActions.OnClick)
        approve()
        waitForError()

        shown = shown.copy(status = RequestStatus.APPROVED)
        compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        node(R.string.request_answered_by_other).assertExists()
    }

    @Test
    fun `an error is said by a screen reader when it appears`() {
        show { ErrorNote("No connection") }
        val note = compose.onNode(hasText("🍂", substring = true)).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, note.config[SemanticsProperties.LiveRegion])
    }
}

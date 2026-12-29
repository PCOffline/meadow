package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Backend
import dev.pcoffline.meadow.data.Connectivity
import dev.pcoffline.meadow.data.FriendlyException
import dev.pcoffline.meadow.data.InviteLinkPreview
import dev.pcoffline.meadow.data.InviteLinkStatus
import dev.pcoffline.meadow.ui.circle.AcceptInviteDialog
import dev.pcoffline.meadow.ui.circle.InvitePreviewViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** An invite link, opened with and without a connection. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class InviteDialogTest : ScreenTest() {
    private val taps = mutableListOf<String>()
    private var failure: Exception? = null
    private val viewModel = InvitePreviewViewModel("token") {
        failure?.let { throw it }
        InviteLinkPreview("Robin", "🌻", InviteLinkStatus.OK)
    }

    @After
    fun online() = Connectivity.set(true)

    private fun dialog() = show { AcceptInviteDialog("token", onClose = { taps += "close" }, onLater = { taps += "later" }, viewModel) }

    private fun waitFor(@StringRes id: Int, vararg args: Any) =
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(id, *args), substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `an invite that can't load offline is kept, and loads once the phone is online`() {
        Connectivity.set(false)
        failure = Backend.CallFailed("", unreachable = true, code = null, cause = null)
        dialog()
        waitFor(R.string.error_offline)
        node(R.string.action_ok).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("later"), taps)

        failure = null
        Connectivity.set(true)
        waitFor(R.string.accept_invite_title, "Robin")
        node(R.string.accept_invite_yes).assertExists()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `an invite that the server refuses is done with`() {
        failure = FriendlyException(R.string.error_generic)
        dialog()
        waitFor(R.string.error_generic)
        node(R.string.action_ok).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("close"), taps)
    }
}

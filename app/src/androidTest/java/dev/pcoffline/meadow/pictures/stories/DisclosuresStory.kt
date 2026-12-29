package dev.pcoffline.meadow.pictures.stories

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.enforcement.ProtectionState
import dev.pcoffline.meadow.ui.setup.SetupScreen
import org.junit.Test

/** What Meadow says before it asks for usage access and for the garden keeper. */
class DisclosuresStory : Story("What Meadow says before you turn a permission on") {
    private val nothingOn = ProtectionState(
        usageAccess = false, accessibility = false, notifications = false, overlay = false,
        deviceAdmin = false, batteryUnrestricted = false, notificationListener = false,
    )

    private fun text(id: Int) = compose.activity.getString(id)
    private fun allow(step: Int) = compose.onAllNodesWithText(text(R.string.setup_step_allow))[step].performScrollTo().performClick()
    private fun inDialog(id: Int) = compose.onNode(hasText(text(id)) and hasAnyAncestor(isDialog()))

    @Test
    fun story() {
        show(firstCaption = "Setup, with nothing on yet.") { SetupScreen(onDone = {}, read = { nothingOn }) }
        step("Usage access: the dialog names what a request tells, and your progress.") {
            allow(0)
            inDialog(R.string.disclosure_usage).assertExists()
        }
        step("The garden keeper: the dialog names the browser's address bar.") {
            inDialog(R.string.disclosure_not_now).performClick()
            allow(1)
            inDialog(R.string.disclosure_keeper).assertExists()
        }
    }
}

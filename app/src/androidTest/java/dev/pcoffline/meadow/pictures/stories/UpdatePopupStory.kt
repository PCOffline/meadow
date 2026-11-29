package dev.pcoffline.meadow.pictures.stories

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.UpdateDemo
import dev.pcoffline.meadow.ui.update.UpdateDialog
import dev.pcoffline.meadow.ui.update.UpdatePhase
import org.junit.Test

/** A new version: its notes in the pop-up, then Update, Close and Remind me later. */
class UpdatePopupStory : Story("See what's new in an update, then update") {
    private var update by mutableStateOf(UpdateDemo.highlight)
    private var phase by mutableStateOf<UpdatePhase>(UpdatePhase.Ready)
    private var open by mutableStateOf(true)

    // The buttons stay under the notes, outside the part that scrolls.
    private fun tap(id: Int) = compose.onNodeWithText(compose.activity.getString(id)).performClick()

    @Test
    fun story() {
        show(firstCaption = "Meadow 0.7.0 is ready. The highlight's title is above its whole picture.") {
            if (open) {
                UpdateDialog(
                    update, phase,
                    onUpdate = { phase = UpdatePhase.Downloading(0.42f) },
                    onRemindLater = { open = false },
                    onDismiss = { open = false },
                    onAllow = {},
                    onClose = { open = false },
                    picture = { R.drawable.demo_update_highlight },
                )
            }
        }
        step("Scroll to New. The highlight's line isn't there again.") {
            compose.onNodeWithText("Update notes say in plain words", substring = true).performScrollTo()
        }
        step("Update: the download starts in the pop-up.") { tap(R.string.settings_updates_install) }
        step("Close: the download goes on in the background.") { tap(R.string.update_close) }
        step("A release with no notable change says so.") {
            compose.runOnUiThread {
                update = UpdateDemo.stability
                phase = UpdatePhase.Ready
                open = true
            }
        }
        step("Remind me later closes it. A notification comes in an hour.") { tap(R.string.update_remind_later) }
    }
}

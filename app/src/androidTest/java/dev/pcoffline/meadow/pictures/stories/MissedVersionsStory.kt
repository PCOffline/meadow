package dev.pcoffline.meadow.pictures.stories

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.UpdateDemo
import dev.pcoffline.meadow.ui.update.UpdateDialog
import dev.pcoffline.meadow.ui.update.UpdatePhase
import org.junit.Test

/** A phone that missed several versions: the pop-up shows what is new in each one. */
class MissedVersionsStory : Story("See what's new in each version you missed") {
    private fun scrollTo(text: String) {
        compose.onNodeWithText(text, substring = true).performScrollTo()
    }

    @Test
    fun story() {
        show(firstCaption = "The phone has 0.6.1, and 0.7.1 is ready. The newest version is at the top.") {
            UpdateDialog(
                UpdateDemo.missed, UpdatePhase.Ready,
                onUpdate = {}, onRemindLater = {}, onDismiss = {}, onAllow = {}, onClose = {},
                picture = { R.drawable.demo_update_highlight },
            )
        }
        step("Scroll down: 0.7.0 has its highlight, its picture and its lists.") { scrollTo("Update notes say in plain words") }
        step("Under it are the fixes of 0.6.2, the oldest missed version.") { scrollTo("Each limit preset stays whole") }
    }
}

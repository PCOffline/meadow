package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.settings.SettingsScreen
import dev.pcoffline.meadow.update.Updater
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.IOException

/** Settings opens at its top, also after a background check for updates failed. */
class SettingsTopStory : Story("Settings opens at the top after a failed update check") {
    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun story() {
        val updater = Updater(compose.activity.applicationContext, open = { throw IOException("offline") })
        runBlocking { updater.check() }
        show(firstCaption = "A background check for updates failed. Settings still opens at its top.") {
            Box(Modifier.statusBarsPadding()) {
                SettingsScreen(DemoGarden.robin, onBack = {}, onOpenSetup = {}, onOpenProfile = {}, onOpenLegal = {}, updater = updater)
            }
        }
        step("The Updates card, further down, says what went wrong.") {
            compose.onNode(hasText(text(R.string.error_offline), substring = true)).performScrollTo()
        }
        step("A check that a tap starts still brings its message into view.") {
            compose.onNodeWithText(text(R.string.settings_updates_check)).performScrollTo().performClick()
        }
    }
}

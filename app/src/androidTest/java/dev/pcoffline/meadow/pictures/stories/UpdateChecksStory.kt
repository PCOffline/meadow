package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.settings.UpdatesCard
import dev.pcoffline.meadow.update.Updater
import org.junit.Test

/** Settings › Updates: how often Meadow checks, and whether it may use mobile data (#253). */
class UpdateChecksStory : Story("Choose how often Meadow checks for updates, and allow mobile data") {
    private fun tap(id: Int) = compose.onNodeWithText(compose.activity.getString(id)).performScrollTo().performClick()

    @Test
    fun story() {
        val store = AppGraph.store
        val auto = store.autoUpdate.value
        val every = store.updateEveryMinutes.value
        val mobile = store.updateOnMobile.value
        store.setAutoUpdate(true)
        store.setUpdateEvery(12 * 60)
        store.setUpdateOnMobile(false)
        try {
            show(firstCaption = "At first, Meadow checks every 12 hours, on Wi-Fi only.") {
                val updater = remember { Updater(compose.activity) }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { UpdatesCard(updater) }
            }
            step("Every 4 hours: the next check comes 4 hours after the last one.") { tap(R.string.settings_updates_every_4h) }
            step("Check on mobile data: a check no longer waits for Wi-Fi.") { tap(R.string.settings_updates_mobile) }
            step("Check for updates off: How often and mobile data grey out, and keep their choice.") { tap(R.string.settings_updates_auto) }
            step("Check for updates on again: the same choices come back.") { tap(R.string.settings_updates_auto) }
        } finally {
            store.setAutoUpdate(auto)
            store.setUpdateEvery(every)
            store.setUpdateOnMobile(mobile)
        }
    }
}

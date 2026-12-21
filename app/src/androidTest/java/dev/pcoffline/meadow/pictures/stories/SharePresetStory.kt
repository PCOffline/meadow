package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.pictures.Device
import dev.pcoffline.meadow.ui.limits.PresetCardMessage
import org.junit.Test

/**
 * A preset shared in a chat (#255): the card that I sent, and the card that a Bumblebee sent me,
 * with Save this preset. The presets are kept on the screen here, not on an account.
 */
class SharePresetStory : Story("Save a preset that a Bumblebee shared") {
    private fun text(id: Int) = compose.activity.getString(id)

    private val noNights = LimitPreset("", "No nights", AppLimit("", "", 60, 0, schedule = Schedule((1..7).associateWith { listOf(TimeWindow(420, 1320)) })))
    private fun card(from: String) = ChatMessage("m-$from", from, "Shared a preset: No nights", MessageKind.PRESET, null, Device.now.toInstant().toEpochMilli(), pending = false, preset = noNights)

    @Test
    fun story() {
        show(firstCaption = "My card says \"Shared preset\". The card that Noa sent me has Save this preset.") {
            var mine by remember { mutableStateOf(emptyList<LimitPreset>()) }
            val flow = remember { snapshotFlow { mine } }
            Column(Modifier.padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PresetCardMessage(card("me"), mine = true, presets = flow, save = { _, _ -> })
                PresetCardMessage(card("noa"), mine = false, presets = flow, save = { preset, all -> mine = all + preset.copy(id = "p0") })
            }
        }
        step("A tap saves it to my presets. The card then says \"In your presets\".") {
            compose.onNodeWithText(text(R.string.preset_save_this)).performClick()
        }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitCardMode
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import org.junit.Test

/** A preset shared in a chat (#255): its name, its week and its limit, and Save this preset. */
class SharedPresetStory : Story("Save a preset that someone shared") {
    @Test
    fun story() {
        val now = System.currentTimeMillis()
        val nights = AppLimit("", "", 60, 0, schedule = Schedule.everyDay(TimeWindow(420, 1320)))
        val messages = listOf(
            ChatMessage("t1", DemoGarden.maya.uid, "I use this one for every app at night.", MessageKind.TEXT, null, now - 60_000, pending = false),
            ChatMessage(
                "p1", DemoGarden.maya.uid, "", MessageKind.LIMIT, null, now, pending = false,
                limit = nights, limitMode = LimitCardMode.PRESET, presetName = "No nights",
            ),
        )
        show(firstCaption = "Maya's shared preset shows its name, a small week, its limit and Save this preset.") {
            Box(Modifier.statusBarsPadding()) { ChatContent(DemoGarden.robin, DemoGarden.chat, messages, savePreset = { _, _ -> }) }
        }
        step("Save this preset adds it to Robin's presets, and says so.") {
            compose.onNode(hasText(compose.activity.getString(R.string.preset_card_save))).performScrollTo().performClick()
        }
    }
}

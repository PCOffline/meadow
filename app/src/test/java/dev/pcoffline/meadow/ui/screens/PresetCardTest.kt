package dev.pcoffline.meadow.ui.screens

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitCardMode
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import dev.pcoffline.meadow.ui.limits.LimitCardMessage
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A limit preset shared in a chat (#255): the card, Save this preset, and In your presets. Drawn on
 * the same tall, dense phone as the other limit cards (LimitSharingTest), where the week's day
 * names are drawn as on a phone. The dialogs of presets are in PresetsScreenTest.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class PresetCardTest : ScreenTest() {
    private val nights = LimitPreset("p0", "No nights", AppLimit("", "", dailyMinutes = 60, weeklyMinutes = 0))
    private val work = LimitPreset("p1", "Work hours off", AppLimit("", "", dailyMinutes = 30, weeklyMinutes = 0))

    private fun card(from: String) = ChatMessage(
        "c1", from, "", MessageKind.LIMIT, null, System.currentTimeMillis(), pending = false,
        limit = nights.limit, limitMode = LimitCardMode.PRESET, presetName = nights.name,
    )

    @Test
    fun `a shared preset shows its name and limit, and the person it was sent to can save it`() {
        val saved = mutableListOf<Pair<String, AppLimit>>()
        show {
            ChatContent(
                DemoGarden.robin, DemoGarden.chat, listOf(card(DemoGarden.maya.uid)), requestCard = { id, _ -> Text("Request $id") }, onCopyLimit = {},
                savePreset = { n, l -> saved += n to l },
            )
        }
        node(R.string.preset_card).assertExists()
        compose.onNode(hasText("No nights")).assertExists()
        compose.onNodeWithContentDescription(text(R.string.preset_week_of, "No nights")).assertExists()
        assertAccessible()
        node(R.string.preset_card_save).performScrollTo().performClick()
        compose.waitUntil(5_000) { saved.isNotEmpty() }
        assertEquals(listOf("No nights" to nights.limit), saved)
    }

    @Test
    fun `a shared preset I have, by name in any case and by limit, says so in place of Save this preset`() {
        val mine = nights.copy(name = "no NIGHTS")
        show {
            LimitCardMessage(
                DemoGarden.chat.id, card(DemoGarden.maya.uid), mine = false, fromBumblebee = false, senderName = "Maya", onCopy = {},
                savePreset = { _, _ -> }, ownPresets = flowOf(listOf(mine)),
            )
        }
        node(R.string.preset_card_have).assertExists()
        node(R.string.preset_card_save).assertDoesNotExist()
        assertAccessible(requireHeading = false)
    }

    @Test
    fun `a shared preset whose name I use for another limit can still be saved`() {
        show {
            LimitCardMessage(
                DemoGarden.chat.id, card(DemoGarden.maya.uid), mine = false, fromBumblebee = false, senderName = "Maya", onCopy = {},
                savePreset = { _, _ -> }, ownPresets = flowOf(listOf(work.copy(name = nights.name))),
            )
        }
        node(R.string.preset_card_save).assertIsEnabled()
        node(R.string.preset_card_have).assertDoesNotExist()
    }

    @Test
    fun `my own shared preset has no button`() {
        show {
            ChatContent(DemoGarden.robin, DemoGarden.chat, listOf(card(DemoGarden.robin.uid)), requestCard = { id, _ -> Text("Request $id") }, onCopyLimit = {})
        }
        node(R.string.preset_card).assertExists()
        node(R.string.preset_card_save).assertDoesNotExist()
    }

    @Test
    fun `a preset that can't be saved says why`() {
        show {
            ChatContent(
                DemoGarden.robin, DemoGarden.chat, listOf(card(DemoGarden.maya.uid)), requestCard = { id, _ -> Text("Request $id") }, onCopyLimit = {},
                savePreset = { _, _ -> throw dev.pcoffline.meadow.data.FriendlyException(R.string.preset_name_taken) },
            )
        }
        node(R.string.preset_card_save).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.preset_name_taken), substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }
}

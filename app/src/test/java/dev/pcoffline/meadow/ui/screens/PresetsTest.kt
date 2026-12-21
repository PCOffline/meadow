package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChangeOutcome
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorMenu
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.components.ShareCommitment
import dev.pcoffline.meadow.ui.limits.PresetCardMessage
import dev.pcoffline.meadow.ui.limits.PresetsScreen
import dev.pcoffline.meadow.ui.limits.SavePresetDialog
import dev.pcoffline.meadow.ui.settings.SettingsScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Limit presets (#255): the chips in the editor, Save as a preset, the list, where it opens, and the shared card. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class PresetsTest : ScreenTest() {
    private val pkg = "com.instagram.android"
    private val own = AppLimit(pkg, "Instagram", dailyMinutes = 30, weeklyMinutes = 0, plant = 2)
    private val nights = Schedule((1..7).associateWith { listOf(TimeWindow(420, 1320)) })
    private val work = Schedule((1..5).associateWith { listOf(TimeWindow(0, 540), TimeWindow(1080, 1440)) })
    private val noNights = LimitPreset("p0", "No nights", AppLimit("", "", 60, 0, schedule = nights))
    private val workOff = LimitPreset("p1", "Work hours off", AppLimit("", "", 20, 0, schedule = work))
    private val presets = listOf(noNights, workOff)

    /** The editor for Instagram's limit, telling [proposed] what its fields hold. */
    private fun editor(proposed: (AppLimit) -> Unit, presets: List<LimitPreset> = this.presets, bumblebees: Int = 0) = show {
        Column {
            BackTopBar(text(R.string.limit_editor_existing), onBack = {})
            LimitEditor(
                pkg,
                LimitEditorState(existing = own, appName = "Instagram", bumblebeeCount = bumblebees, loaded = true, presets = presets),
                onDone = {},
                save = { _, _, _ -> ChangeOutcome.APPLIED },
                onProposed = proposed,
            )
        }
    }

    private fun chip(name: String) = compose.onNode(hasText(name) and hasClickAction())

    private val picked = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Picked")

    @Test
    fun `a tap on a preset copies it, and the limit stays the app's own`() {
        var limit: AppLimit? = null
        editor({ limit = it })
        node(R.string.preset_start_from).assertExists()
        chip("No nights").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(own.copy(dailyMinutes = 60, schedule = nights), limit)
        chip("No nights").assert(picked)
        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "No nights")).assertExists()
        assertAccessible()
    }

    @Test
    fun `a tap on the picked preset does nothing`() {
        var limit: AppLimit? = null
        editor({ limit = it })
        chip("No nights").performScrollTo().performClick()
        compose.waitForIdle()
        val copied = limit
        chip("No nights").performClick()
        compose.waitForIdle()
        assertEquals(copied, limit)
        chip("No nights").assert(picked)
    }

    @Test
    fun `x brings back the limit from before any preset, also after another preset was picked`() {
        var limit: AppLimit? = null
        editor({ limit = it })
        chip("No nights").performScrollTo().performClick()
        chip("Work hours off").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(own.copy(dailyMinutes = 20, schedule = work), limit)
        chip("Work hours off").assert(picked)
        compose.onAllNodes(picked).assertCountEquals(1)

        compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).performClick()
        compose.waitForIdle()
        assertEquals(own, limit)
        compose.onAllNodes(picked).assertCountEquals(0)
        compose.onAllNodesWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).assertCountEquals(0)
    }

    @Test
    fun `without presets the editor shows no chips`() {
        editor({}, presets = emptyList())
        node(R.string.preset_start_from).assertDoesNotExist()
    }

    @Test
    fun `a looser preset still needs the Bumblebees' approval`() {
        editor({}, bumblebees = 2)
        chip("No nights").performScrollTo().performClick()
        node(R.string.limit_editor_ask).performScrollTo().assertExists()
    }

    @Test
    fun `the editor's menu saves as a preset and opens the presets`() {
        var saving = 0
        var opened = 0
        show { LimitEditorMenu(canSavePreset = true, onSavePreset = { saving++ }, onOpenPresets = { opened++ }) }
        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        node(R.string.preset_save_as).performClick()
        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        node(R.string.presets_title).performClick()
        assertEquals(1, saving)
        assertEquals(1, opened)
    }

    @Test
    fun `with no limit set, there is nothing to save as a preset`() {
        show { LimitEditorMenu(canSavePreset = false, onSavePreset = {}, onOpenPresets = {}) }
        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        node(R.string.preset_save_as).assertIsNotEnabled()
        node(R.string.presets_title).assertIsEnabled()
    }

    @Test
    fun `a name is needed, up to 30 letters, and one that no preset has`() {
        var saved: String? = null
        var closed = 0
        show { SavePresetDialog(own, presets, onDismiss = { closed++ }, save = { saved = it }) }
        val name = compose.onNode(hasSetTextAction())
        val save = compose.onNode(hasText(text(R.string.action_save)) and hasClickAction())
        save.assertIsNotEnabled()

        name.performTextReplacement("no NIGHTS")
        node(R.string.preset_name_taken).assertExists()
        save.assertIsNotEnabled()

        name.performTextReplacement("a".repeat(31))
        node(R.string.preset_name_long, 30).assertExists()
        save.assertIsNotEnabled()

        name.performTextReplacement(" Evenings ")
        node(R.string.preset_name_taken).assertDoesNotExist()
        save.assertIsEnabled().performClick()
        compose.waitUntil(5_000) { closed == 1 }
        assertEquals("Evenings", saved)
    }

    @Test
    fun `with 20 presets, the dialog says so at once`() {
        val full = List(LimitPreset.MAX) { LimitPreset("p$it", "Preset $it", noNights.limit) }
        show { SavePresetDialog(own, full, onDismiss = {}, save = {}) }
        node(R.string.preset_full, 20).assertExists()
        compose.onNode(hasText(text(R.string.action_save)) and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `the list shows each preset with what it holds, and deletes one`() {
        val deleted = mutableListOf<String>()
        show { PresetsScreen(onBack = {}, presets = flowOf(presets), delete = { deleted += it }) }
        node(R.string.presets_title).assertExists()
        chipText("No nights").assertExists()
        chipText("Work hours off").assertExists()
        compose.onNodeWithContentDescription(text(R.string.preset_delete, "Work hours off")).performClick()
        compose.waitUntil(5_000) { deleted.isNotEmpty() }
        assertEquals(listOf("p1"), deleted)
        assertAccessible()
    }

    @Test
    fun `with no presets, the list says how to make one`() {
        show { PresetsScreen(onBack = {}, presets = flowOf(emptyList()), delete = {}) }
        node(R.string.presets_empty).assertExists()
        assertAccessible()
    }

    @Test
    fun `Settings open the presets`() {
        var opened = 0
        show { SettingsScreen(DemoGarden.robin, onBack = {}, onOpenSetup = {}, onOpenProfile = {}, onOpenLegal = {}, onOpenPresets = { opened++ }) }
        node(R.string.presets_title).performScrollTo().performClick()
        assertEquals(1, opened)
    }

    private fun card(preset: LimitPreset = noNights) = ChatMessage(
        "m1", "bee", "Shared a preset: ${preset.name}", MessageKind.PRESET, null, 0L, pending = false, preset = preset.copy(id = ""),
    )

    @Test
    fun `a preset sent to me can be saved to my presets, and then says so`() {
        var own by mutableStateOf(listOf(workOff))
        val saved = mutableListOf<Pair<LimitPreset, List<LimitPreset>>>()
        val ownFlow = snapshotFlow { own }
        show {
            PresetCardMessage(card(), mine = false, presets = ownFlow, save = { preset, all ->
                saved += preset to all
                own = all + preset.copy(id = "p2")
            })
        }
        node(R.string.preset_card_shared).assertExists()
        chipText("No nights").assertExists()
        assertAccessible(requireHeading = false)
        node(R.string.preset_save_this).performClick()
        compose.waitUntil(5_000) { saved.isNotEmpty() }
        assertEquals("No nights", saved.single().first.name)
        assertEquals(listOf(workOff), saved.single().second)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.preset_card_have))).fetchSemanticsNodes().isNotEmpty() }
        node(R.string.preset_save_this).assertDoesNotExist()
    }

    @Test
    fun `a preset with a name that I use for another limit isn't taken for mine`() {
        val mine = LimitPreset("p0", "no NIGHTS", workOff.limit)
        show { PresetCardMessage(card(), mine = false, presets = flowOf(listOf(mine)), save = { _, _ -> }) }
        node(R.string.preset_save_this).assertIsEnabled()
        node(R.string.preset_card_have).assertDoesNotExist()
    }

    @Test
    fun `the preset card I sent has nothing to save`() {
        show { PresetCardMessage(card(), mine = true, presets = flowOf(emptyList()), save = { _, _ -> }) }
        node(R.string.preset_card_shared).assertExists()
        node(R.string.preset_save_this).assertDoesNotExist()
    }

    @Test
    fun `Share opens the share sheet with the preset`() {
        show { PresetsScreen(onBack = {}, presets = flowOf(presets), delete = {}) }
        compose.onNodeWithContentDescription(text(R.string.preset_share, "No nights")).performClick()
        val shared = ShareCommitment.shared.value
        assertEquals(noNights, shared?.preset)
        assertTrue(shared?.text.orEmpty().contains("No nights"))
        ShareCommitment.close()
    }

    private fun chipText(name: String) = compose.onNode(hasText(name))
}

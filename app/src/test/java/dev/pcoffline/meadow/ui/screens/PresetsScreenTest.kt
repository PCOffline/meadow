package dev.pcoffline.meadow.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.components.ShareCommitment
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorMenu
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.limits.PresetsList
import dev.pcoffline.meadow.ui.limits.SavePresetDialog
import dev.pcoffline.meadow.ui.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Limit presets (#255): Save as a preset, the list, the shared card and the ways in. Dialogs open
 * here, so the screen has no qualifiers (a tall phone never settles while a dialog is open).
 */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class PresetsScreenTest : ScreenTest() {
    private val tiktok = AppLimit("com.zhiliaoapp.musically", "TikTok", dailyMinutes = 60, weeklyMinutes = 0, breaks = Breaks(45, 15))
    private val nights = LimitPreset("p0", "No nights", AppLimit("", "", dailyMinutes = 60, weeklyMinutes = 0))
    private val work = LimitPreset("p1", "Work hours off", AppLimit("", "", dailyMinutes = 30, weeklyMinutes = 0))

    private fun nameField() = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))

    private fun saveButton() = compose.onNode(hasText(text(R.string.action_save)) and hasAnyAncestor(isDialog()))

    @Test
    fun `the editor menu has Save as a preset and Limit presets`() {
        var saves = 0
        var opens = 0
        show { BackTopBar("TikTok", onBack = {}) { LimitEditorMenu(onSave = { saves++ }, onOpenPresets = { opens++ }) } }
        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        node(R.string.preset_save_as).assertExists()
        node(R.string.presets_title).performClick()
        assertEquals(0 to 1, saves to opens)
        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        node(R.string.preset_save_as).performClick()
        assertEquals(1 to 1, saves to opens)
    }

    @Test
    fun `a name is needed, of up to 30 letters, that no other preset has in any case`() {
        val saved = mutableListOf<Pair<String, AppLimit>>()
        var closed = 0
        show { SavePresetDialog(tiktok, listOf(nights, work), onDismiss = { closed++ }, save = { n, l, _ -> saved += n to l }) }
        node(R.string.preset_save_as).assertExists()
        node(R.string.preset_name).assertExists()
        // Nothing typed: Save is off, with no note yet.
        saveButton().assertIsNotEnabled()
        node(R.string.preset_name_needed).assertDoesNotExist()

        nameField().performTextInput("NO nights")
        node(R.string.preset_name_taken).assertExists()
        saveButton().assertIsNotEnabled()
        nameField().performTextReplacement("x".repeat(31))
        node(R.string.preset_name_long).assertExists()
        saveButton().assertIsNotEnabled()
        nameField().performTextReplacement("   ")
        node(R.string.preset_name_needed).assertExists()
        saveButton().assertIsNotEnabled()

        nameField().performTextReplacement("Evenings")
        node(R.string.preset_name_taken).assertDoesNotExist()
        saveButton().assertIsEnabled()
        assertAccessible(requireHeading = false)
        saveButton().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { closed == 1 }
        assertEquals(listOf("Evenings" to tiktok), saved)
    }

    @Test
    fun `Save as a preset in the editor saves the limit as the editor shows it`() {
        val saved = mutableListOf<AppLimit>()
        var done = 0
        show {
            LimitEditor(
                tiktok.packageName, LimitEditorState(existing = tiktok, appName = "TikTok", loaded = true), onDone = {},
                savingPreset = true, onSavingPresetDone = { done++ }, savePreset = { _, l, _ -> saved += l },
            )
        }
        nameField().performTextInput("Evenings")
        saveButton().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { done == 1 }
        assertEquals(listOf(tiktok), saved)
    }

    @Test
    fun `with 20 presets, nothing can be saved`() {
        val full = (0 until LimitPreset.MAX).map { nights.copy(id = "p$it", name = "n$it") }
        show { SavePresetDialog(tiktok, full, onDismiss = {}, save = { _, _, _ -> }) }
        node(R.string.presets_full).assertExists()
        nameField().performTextInput("Evenings")
        saveButton().assertIsNotEnabled()
    }

    @Test
    fun `a limit that holds nothing back can't be saved as a preset`() {
        show { SavePresetDialog(AppLimit("com.a", "A", 0, 0), emptyList(), onDismiss = {}, save = { _, _, _ -> }) }
        node(R.string.error_set_a_limit).assertExists()
        nameField().performTextInput("Evenings")
        saveButton().assertIsNotEnabled()
    }

    @Test
    fun `Cancel closes the dialog and saves nothing`() {
        var closed = 0
        var saves = 0
        show { SavePresetDialog(tiktok, emptyList(), onDismiss = { closed++ }, save = { _, _, _ -> saves++ }) }
        nameField().performTextInput("Evenings")
        node(R.string.action_cancel).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1 to 0, closed to saves)
    }

    @Test
    fun `the list shows each preset with what it holds back, to share or delete`() {
        val shared = mutableListOf<LimitPreset>()
        val deleted = mutableListOf<LimitPreset>()
        show {
            Column {
                BackTopBar(text(R.string.presets_title), onBack = {})
                PresetsList(listOf(nights, work), onShare = { shared += it }, delete = { deleted += it })
            }
        }
        compose.onNode(hasText("No nights")).assertExists()
        compose.onNode(hasText("Work hours off")).assertExists()
        assertAccessible()
        compose.onNodeWithContentDescription(text(R.string.preset_share_named, "Work hours off")).performClick()
        assertEquals(listOf(work), shared)
        compose.onNodeWithContentDescription(text(R.string.preset_delete, "No nights")).performClick()
        compose.waitUntil(5_000) { deleted.isNotEmpty() }
        assertEquals(listOf(nights), deleted)
    }

    @Test
    fun `with no presets, the list says how to make one`() {
        show {
            Column {
                BackTopBar(text(R.string.presets_title), onBack = {})
                PresetsList(emptyList(), onShare = {})
            }
        }
        node(R.string.presets_empty).assertExists()
        assertAccessible()
    }

    @Test
    fun `Settings opens Limit presets`() {
        var opens = 0
        show { SettingsScreen(DemoGarden.robin, onBack = {}, onOpenSetup = {}, onOpenProfile = {}, onOpenLegal = {}, onOpenPresets = { opens++ }) }
        node(R.string.presets_title).performScrollTo().performClick()
        assertEquals(1, opens)
    }

    @Test
    fun `sharing a preset offers its card in Meadow and its words in other apps`() {
        ShareCommitment.openPreset(app.resources, nights)
        val shared = ShareCommitment.shared.value!!
        assertEquals(nights, shared.preset)
        assertEquals(null, shared.limit)
        assertTrue(shared.text.contains("No nights"))
        ShareCommitment.close()
    }
}

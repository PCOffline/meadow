package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChangeOutcome
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.PresetNames
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.data.holdsBack
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorMenu
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.limits.PresetsScreen
import dev.pcoffline.meadow.ui.limits.SavePresetDialog
import org.junit.Test

/**
 * Limit presets (#255): the editor starts from a preset, × brings back the limit from before,
 * Save as a preset names a new one, and Limit presets lists and deletes them. The presets are
 * kept on the screen here, not on an account.
 */
class LimitPresetsStory : Story("Start a limit from a preset, and save one") {
    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private val own = AppLimit("com.instagram.android", "Instagram", dailyMinutes = 30, weeklyMinutes = 0)
    private val noNights = LimitPreset("p0", "No nights", AppLimit("", "", 60, 0, schedule = Schedule((1..7).associateWith { listOf(TimeWindow(420, 1320)) })))
    private val workOff = LimitPreset(
        "p1", "Work hours off",
        AppLimit("", "", 30, 0, schedule = Schedule((1..5).associateWith { listOf(TimeWindow(0, 540), TimeWindow(1080, 1440)) })),
    )
    private val longName = "Weekdays after school and work"

    /** The editor and the list of presets, as the app goes from one to the other. */
    @Composable
    private fun Presets() {
        var presets by remember { mutableStateOf(listOf(noNights, workOff)) }
        var onList by remember { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        var proposed by remember { mutableStateOf<AppLimit?>(null) }
        if (onList) {
            PresetsScreen(
                onBack = { onList = false },
                presets = remember { snapshotFlow { presets } },
                delete = { id -> presets = presets.filterNot { it.id == id } },
            )
            return
        }
        Column {
            BackTopBar(text(R.string.limit_editor_existing), onBack = {}) {
                LimitEditorMenu(canSavePreset = proposed?.holdsBack == true, onSavePreset = { saving = true }, onOpenPresets = { onList = true })
            }
            LimitEditor(
                own.packageName,
                LimitEditorState(existing = own, appName = own.appName, loaded = true, presets = presets),
                onDone = {},
                save = { _, _, _ -> ChangeOutcome.APPLIED },
                onProposed = { proposed = it },
            )
        }
        val limit = proposed
        if (saving && limit != null) {
            SavePresetDialog(limit, presets, onDismiss = { saving = false }, save = { name ->
                presets = PresetNames.sorted(presets + LimitPreset.of(PresetNames.freeId(presets)!!, name, limit))
            })
        }
    }

    private fun chip(name: String) = compose.onNode(hasText(name) and hasClickAction())

    private fun more() = compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()

    @Test
    fun story() {
        show(firstCaption = "Instagram's limit is 30m a day. \"Start from a preset\" has a chip for each preset.") { Presets() }
        step("A tap on No nights copies its daily limit and its hours. The chip is picked and has an ×.") {
            chip("No nights").performScrollTo().performClick()
        }
        step("A tap on Work hours off copies it in place of No nights.") {
            chip("Work hours off").performScrollTo().performClick()
        }
        step("× brings back the limit from before any preset: 30m a day, all day.") {
            compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).performClick()
        }
        step("The menu has Save as a preset and Limit presets.") { more() }
        step("Save as a preset asks for a name. Save waits for one.") {
            compose.onNodeWithText(text(R.string.preset_save_as)).performClick()
        }
        step("A name that a preset has can't be saved, whatever the case.") {
            compose.onNode(hasSetTextAction()).performTextReplacement("no NIGHTS")
        }
        step("A name has up to 30 letters.") {
            compose.onNode(hasSetTextAction()).performTextReplacement("$longName!")
        }
        step("A name of 30 letters can be saved.") {
            compose.onNode(hasSetTextAction()).performTextReplacement(longName)
        }
        step("The preset is saved. Its chip shows with the others, in order of name.") {
            compose.onNode(hasText(text(R.string.action_save)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            chip(longName).performScrollTo()
        }
        step("Limit presets lists each preset with what it holds.") {
            more()
            compose.onNodeWithText(text(R.string.presets_title)).performClick()
        }
        step("Delete takes Work hours off out of the list.") {
            compose.onNodeWithContentDescription(text(R.string.preset_delete, "Work hours off")).performClick()
        }
    }
}

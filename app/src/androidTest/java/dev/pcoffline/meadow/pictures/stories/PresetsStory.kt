package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.Presets
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorMenu
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import dev.pcoffline.meadow.ui.limits.PresetsList
import org.junit.Test

/** Start a limit from a preset, save one, and see them all in Limit presets (#255). */
class PresetsStory : Story("Start a limit from a preset, and save your own") {
    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun nameField() = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))

    @Test
    fun story() {
        val tiktok = AppLimit("com.zhiliaoapp.musically", "TikTok", dailyMinutes = 45, weeklyMinutes = 0)
        val presets = mutableStateListOf(
            LimitPreset("p0", "No nights", AppLimit("", "", 60, 0, schedule = Schedule.everyDay(TimeWindow(420, 1320)), breaks = Breaks(45, 15))),
            LimitPreset(
                "p1", "Work hours off",
                AppLimit("", "", 30, 0, schedule = Schedule((1..5).associateWith { listOf(TimeWindow(0, 540), TimeWindow(1080, 1440)) })),
            ),
        )
        var onList by mutableStateOf(false)
        show(firstCaption = "TikTok's limit has Start from a preset, with a chip for each preset.") {
            var saving by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                if (onList) {
                    BackTopBar(text(R.string.presets_title), onBack = { onList = false })
                    PresetsList(presets, onShare = {}, delete = { presets.remove(it) })
                } else {
                    BackTopBar(text(R.string.limit_editor_existing), onBack = {}) {
                        LimitEditorMenu(onSave = { saving = true }, onOpenPresets = { onList = true })
                    }
                    LimitEditor(
                        tiktok.packageName, LimitEditorState(existing = tiktok, appName = tiktok.appName, loaded = true, presets = presets.toList()), onDone = {},
                        savingPreset = saving, onSavingPresetDone = { saving = false },
                        savePreset = { name, limit, current -> presets += LimitPreset(Presets.freeId(current)!!, name.trim(), Presets.partsOf(limit)) },
                    )
                }
            }
        }
        step("A tap on No nights copies it: its hours, its daily limit and its breaks. The chip is filled, with an ×.") {
            compose.onNode(hasText("No nights")).performScrollTo().performClick()
        }
        step("A tap on Work hours off puts it in place of No nights.") {
            compose.onNode(hasText("Work hours off")).performScrollTo().performClick()
        }
        step("A change after the copy keeps the chip picked.") {
            compose.onNode(isToggleable() and hasText(text(R.string.breaks_title))).performScrollTo().performClick()
        }
        step("The × brings back the limit from before any preset.") {
            compose.onNodeWithContentDescription(text(R.string.preset_stop_using, "Work hours off")).performScrollTo().performClick()
        }
        step("The menu has Save as a preset and Limit presets.") {
            compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        }
        step("Save as a preset asks for a name. Save is off until there is one.") {
            compose.onNode(hasText(text(R.string.preset_save_as))).performClick()
        }
        step("A name that another preset has, in any case, can't be saved.") {
            nameField().performTextInput("no nights")
        }
        step("A name can have up to 30 letters.") {
            nameField().performTextReplacement("Evenings, weekends and holidays")
        }
        step("A new name turns Save on.") {
            nameField().performTextReplacement("Evenings")
        }
        step("Save adds the preset. Its chip shows next to the others.") {
            compose.onNode(hasText(text(R.string.action_save)) and hasAnyAncestor(isDialog())).performClick()
        }
        step("Limit presets shows each preset with Share and Delete.") {
            compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
            compose.onNode(hasText(text(R.string.presets_title))).performClick()
        }
        step("Delete takes the preset out of the list.") {
            compose.onNodeWithContentDescription(text(R.string.preset_delete, "Work hours off")).performClick()
        }
    }
}

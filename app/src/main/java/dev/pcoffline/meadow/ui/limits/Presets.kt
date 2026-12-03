@file:OptIn(ExperimentalCoroutinesApi::class, ExperimentalLayoutApi::class)

package dev.pcoffline.meadow.ui.limits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.PresetNameProblem
import dev.pcoffline.meadow.data.Presets
import dev.pcoffline.meadow.data.ProfileState
import dev.pcoffline.meadow.data.holdsBack
import dev.pcoffline.meadow.ui.components.ErrorNote
import dev.pcoffline.meadow.ui.components.Hint
import dev.pcoffline.meadow.ui.components.Loading
import dev.pcoffline.meadow.ui.components.MeadowCard
import dev.pcoffline.meadow.ui.components.ShareCommitment
import dev.pcoffline.meadow.ui.components.asHeading
import dev.pcoffline.meadow.ui.limitText
import dev.pcoffline.meadow.ui.rememberAction
import dev.pcoffline.meadow.ui.stateWhileVisible
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** My limit presets (#255), oldest first, as they change. None while nobody is signed in. */
fun myPresets(): Flow<List<LimitPreset>> =
    // Listened to again only when the account changes, not on every change to the profile.
    AppGraph.sync.profile.map { (it as? ProfileState.Ready)?.profile?.uid }.distinctUntilChanged().flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList()) else AppGraph.presets.presetsOf(uid)
    }

/** The words for [problem] under a preset's name. */
internal fun presetNameText(problem: PresetNameProblem): Int = when (problem) {
    PresetNameProblem.EMPTY -> R.string.preset_name_needed
    PresetNameProblem.TOO_LONG -> R.string.preset_name_long
    PresetNameProblem.TAKEN -> R.string.preset_name_taken
}

/**
 * The presets to start a limit from. A tap on a preset copies it into the limit. The [picked] one
 * is filled; a tap on it does nothing, and its × ([onClear]) brings back the limit from before
 * any preset. Shows nothing when there are no presets.
 */
@Composable
internal fun PresetChips(presets: List<LimitPreset>, picked: String?, enabled: Boolean, onPick: (LimitPreset) -> Unit, onClear: () -> Unit) {
    if (presets.isEmpty()) return
    MeadowCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.preset_start_from), style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading())
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { preset -> PresetChip(preset, on = preset.id == picked, enabled = enabled, onPick = { onPick(preset) }, onClear = onClear) }
        }
    }
}

/** A chip drawn 36dp tall, in a row 48dp tall that takes each tap. */
@Composable
private fun PresetChip(preset: LimitPreset, on: Boolean, enabled: Boolean, onPick: () -> Unit, onClear: () -> Unit) {
    val fill = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val edge = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val ink = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val picked = stringResource(R.string.preset_picked)
    Row(
        Modifier.heightIn(min = 48.dp).drawBehind {
            val inset = (size.height - 36.dp.toPx()) / 2
            val corner = CornerRadius(18.dp.toPx())
            val box = Size(size.width, size.height - 2 * inset)
            drawRoundRect(fill, topLeft = Offset(0f, inset), size = box, cornerRadius = corner)
            drawRoundRect(edge, topLeft = Offset(0f, inset), size = box, cornerRadius = corner, style = Stroke(1.dp.toPx()))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = if (on) 0.dp else 14.dp)
        Box(
            // The picked chip only says so: a tap on it would do nothing.
            if (on) label.semantics(mergeDescendants = true) { stateDescription = picked }
            else label.clickable(enabled = enabled, role = Role.Button, onClick = onPick),
            contentAlignment = Alignment.Center,
        ) {
            Text(preset.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = ink)
        }
        if (on) {
            IconButton(onClick = onClear, enabled = enabled) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.preset_stop_using, preset.name), tint = ink)
            }
        }
    }
}

/** The editor's menu: Save as a preset ([onSave]) and Limit presets ([onOpenPresets]). */
@Composable
internal fun LimitEditorMenu(onSave: () -> Unit, onOpenPresets: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.preset_save_as)) }, onClick = {
                open = false
                onSave()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.presets_title)) }, onClick = {
                open = false
                onOpenPresets()
            })
        }
    }
}

/**
 * Asks for a name and saves [limit] as a preset next to [presets]. Save is off until the name has
 * 1 to 30 letters that no other preset has, and while all 20 places are taken.
 */
@Composable
internal fun SavePresetDialog(
    limit: AppLimit,
    presets: List<LimitPreset>,
    onDismiss: () -> Unit,
    save: suspend (name: String, limit: AppLimit, current: List<LimitPreset>) -> Unit = { n, l, c -> AppGraph.presets.save(n, l, c) },
    // The name as the dialog opens: the gallery shows each note with one.
    startName: String = "",
) {
    var name by rememberSaveable { mutableStateOf(startName) }
    val action = rememberAction()
    val saved = stringResource(R.string.preset_saved)
    // Nothing typed yet is no mistake to point out: Save is only off.
    val problem = Presets.nameProblem(name, presets)?.takeIf { name.isNotEmpty() || it != PresetNameProblem.EMPTY }
    val full = Presets.freeId(presets) == null
    val note = when {
        full -> stringResource(R.string.presets_full)
        !limit.holdsBack -> stringResource(R.string.error_set_a_limit)
        problem != null -> stringResource(presetNameText(problem))
        else -> null
    }
    val canSave = !full && limit.holdsBack && Presets.nameProblem(name, presets) == null && !action.busy
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preset_save_as)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.preset_name)) },
                    singleLine = true,
                    isError = note != null,
                    supportingText = if (note != null) {
                        { Text(note) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    enabled = !action.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                ErrorNote(action.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { action.run(successMessage = saved, onSuccess = onDismiss) { save(name, limit, presets) } }, enabled = canSave) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

class PresetsViewModel : ViewModel() {
    /** Null while loading. */
    val presets: StateFlow<List<LimitPreset>?> = myPresets().stateWhileVisible(this, null)
}

/** Limit presets: each preset, to share or delete. Opens from the editor's menu and from Settings. */
@Composable
fun PresetsScreen(onBack: () -> Unit, viewModel: PresetsViewModel = viewModel { PresetsViewModel() }) {
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val res = LocalResources.current
    Column(Modifier.fillMaxSize()) {
        BackTopBar(stringResource(R.string.presets_title), onBack = onBack)
        PresetsList(presets, onShare = { ShareCommitment.openPreset(res, it) })
    }
}

/** [presets], or a wait while they are null, or a note when there are none. */
@Composable
internal fun PresetsList(
    presets: List<LimitPreset>?,
    onShare: (LimitPreset) -> Unit,
    delete: suspend (LimitPreset) -> Unit = { AppGraph.presets.delete(it.id) },
) {
    val action = rememberAction()
    val deleted = stringResource(R.string.preset_deleted)
    if (presets == null) {
        Loading()
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (presets.isEmpty()) {
            Hint(stringResource(R.string.presets_empty), Modifier.padding(vertical = 12.dp))
        } else {
            MeadowCard(Modifier.fillMaxWidth()) {
                presets.forEachIndexed { i, preset ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PresetRow(preset, enabled = !action.busy, onShare = { onShare(preset) }, onDelete = {
                        action.run(successMessage = deleted) { delete(preset) }
                    })
                }
            }
        }
        ErrorNote(action.error)
    }
}

@Composable
private fun PresetRow(preset: LimitPreset, enabled: Boolean, onShare: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(preset.name, style = MaterialTheme.typography.titleMedium)
            Text(limitText(preset.limit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val shareLabel = stringResource(R.string.preset_share_named, preset.name)
        OutlinedButton(onClick = onShare, enabled = enabled, modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = shareLabel }) {
            Text(stringResource(R.string.preset_share))
        }
        IconButton(onClick = onDelete, enabled = enabled) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.preset_delete, preset.name), tint = MaterialTheme.colorScheme.error)
        }
    }
}

@file:OptIn(ExperimentalLayoutApi::class, ExperimentalCoroutinesApi::class)

package dev.pcoffline.meadow.ui.limits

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.LimitPreset
import dev.pcoffline.meadow.data.PresetNames
import dev.pcoffline.meadow.data.ProfileState
import dev.pcoffline.meadow.ui.components.ErrorNote
import dev.pcoffline.meadow.ui.components.Hint
import dev.pcoffline.meadow.ui.components.Loading
import dev.pcoffline.meadow.ui.components.MeadowCard
import dev.pcoffline.meadow.ui.components.ShareCommitment
import dev.pcoffline.meadow.ui.limitText
import dev.pcoffline.meadow.ui.rememberAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** My limit presets (#255) as they change, by name; none while signed out. */
fun myPresets(): Flow<List<LimitPreset>> =
    // Listened to again only when the account changes, not on every change to the profile.
    AppGraph.sync.profile.map { (it as? ProfileState.Ready)?.profile?.uid }.distinctUntilChanged().flatMapLatest { uid ->
        if (uid == null) flowOf(emptyList()) else AppGraph.presets.observe(uid)
    }

/**
 * Which preset the editor copied, and the fields from [before] any preset was picked. A tap on
 * another preset keeps [before], so × always brings back the limit the editor had first.
 */
internal data class PresetChoice<T>(val picked: String? = null, val before: T? = null) {
    /** The choice after a tap on [id] over the fields [current], or null when [id] is already picked. */
    fun pick(id: String, current: T): PresetChoice<T>? = if (id == picked) null else PresetChoice(id, before ?: current)

    /** No preset picked, and the fields that × brings back. */
    fun clear(current: T): Pair<PresetChoice<T>, T> = PresetChoice<T>() to (before ?: current)

    companion object {
        /** Keeps a choice of JSON fields through rotation. */
        val Saver = listSaver<PresetChoice<String>, String?>(
            save = { listOf(it.picked, it.before) },
            restore = { PresetChoice(it[0], it[1]) },
        )
    }
}

/**
 * "Start from a preset": a chip for each preset. A tap copies one; the picked chip has an × that
 * stops using it. Shows nothing without presets.
 */
@Composable
internal fun PresetChips(
    presets: List<LimitPreset>,
    picked: String?,
    enabled: Boolean,
    onPick: (LimitPreset) -> Unit,
    onClear: () -> Unit,
) {
    if (presets.isEmpty()) return
    val pickedText = stringResource(R.string.preset_picked)
    MeadowCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.preset_start_from), style = MaterialTheme.typography.titleMedium)
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { preset ->
                val on = preset.id == picked
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = on,
                        // The picked preset is copied already: a second tap does nothing.
                        onClick = { if (!on) onPick(preset) },
                        label = { Text(preset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        enabled = enabled,
                        modifier = if (on) Modifier.semantics { stateDescription = pickedText } else Modifier,
                    )
                    if (on) {
                        IconButton(onClick = onClear, enabled = enabled) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.preset_stop_using, preset.name))
                        }
                    }
                }
            }
        }
    }
}

/** Names [limit]'s parts and saves them as a new preset among [presets]. */
@Composable
internal fun SavePresetDialog(
    limit: AppLimit,
    presets: List<LimitPreset>,
    onDismiss: () -> Unit,
    // Tests pass their own; the app saves to my account.
    save: suspend (name: String) -> Unit = { AppGraph.presets.save(it, limit, presets) },
) {
    var name by rememberSaveable { mutableStateOf("") }
    val action = rememberAction()
    val saved = stringResource(R.string.preset_saved)
    val problem = PresetNames.problem(name, presets)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preset_save_as)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.preset_name)) },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = if (problem != null) { { Text(stringResource(problem, PresetNames.problemArg(problem))) } } else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    enabled = !action.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                ErrorNote(action.error)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { action.run(successMessage = saved, onSuccess = onDismiss) { save(name.trim()) } },
                enabled = !action.busy && PresetNames.canSave(name, presets),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** "Limit presets": each of my presets, with Share and Delete. */
@Composable
fun PresetsScreen(
    onBack: () -> Unit,
    presets: Flow<List<LimitPreset>> = remember { myPresets() },
    // Tests pass their own; the app deletes from my account.
    delete: suspend (id: String) -> Unit = { AppGraph.presets.delete(it) },
) {
    val list by presets.collectAsStateWithLifecycle(initialValue = null)
    val action = rememberAction()
    val deleted = stringResource(R.string.preset_deleted)
    val res = LocalResources.current
    Column(Modifier.fillMaxSize()) {
        BackTopBar(stringResource(R.string.presets_title), onBack = onBack)
        val shown = list
        if (shown == null) {
            Loading()
            return@Column
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (shown.isEmpty()) {
                Hint(stringResource(R.string.presets_empty))
            } else {
                MeadowCard(Modifier.fillMaxWidth()) {
                    shown.forEachIndexed { i, preset ->
                        if (i > 0) HorizontalDivider()
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                Text(preset.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    limitText(preset.limit).replaceFirstChar { it.uppercase() },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { ShareCommitment.openPreset(res, preset) }) {
                                Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.preset_share, preset.name))
                            }
                            IconButton(onClick = { action.run(successMessage = deleted) { delete(preset.id) } }, enabled = !action.busy) {
                                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.preset_delete, preset.name))
                            }
                        }
                    }
                }
            }
            ErrorNote(action.error)
        }
    }
}

/**
 * A preset shared in a chat (#255): its name, its week and what it holds. The person it was sent
 * to can save it to their own presets; once they have it, the card says so.
 */
@Composable
internal fun PresetCardMessage(
    message: ChatMessage,
    mine: Boolean,
    presets: Flow<List<LimitPreset>> = remember { myPresets() },
    // Tests pass their own; the app saves to my account.
    save: suspend (preset: LimitPreset, presets: List<LimitPreset>) -> Unit = { preset, all -> AppGraph.presets.save(preset.name, preset.limit, all) },
) {
    val preset = message.preset ?: return
    val own by presets.collectAsStateWithLifecycle(initialValue = null)
    val action = rememberAction()
    val saved = stringResource(R.string.preset_saved)
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        MeadowCard(Modifier.widthIn(max = 320.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.preset_card_shared), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                Text(preset.name, style = MaterialTheme.typography.titleMedium)
                LimitWeek(preset.limit, height = CARD_WEEK_HEIGHT, description = stringResource(R.string.limit_week_of, preset.name))
                Text(limitText(preset.limit).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium)
                if (mine) return@Column
                val list = own
                // The same name and the same limit: it's saved already.
                if (list != null && list.any { it.name.equals(preset.name, ignoreCase = true) && it.limit == preset.limit }) {
                    Text(stringResource(R.string.preset_card_have), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    OutlinedButton(
                        onClick = { action.run(successMessage = saved) { save(preset, list.orEmpty()) } },
                        enabled = list != null && !action.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.preset_save_this)) }
                }
                ErrorNote(action.error)
            }
        }
    }
}

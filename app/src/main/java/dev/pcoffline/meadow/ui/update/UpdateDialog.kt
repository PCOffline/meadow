package dev.pcoffline.meadow.ui.update

import android.content.ActivityNotFoundException
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.BuildConfig
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.components.ErrorNote
import dev.pcoffline.meadow.update.AvailableUpdate
import dev.pcoffline.meadow.update.Highlight
import dev.pcoffline.meadow.update.ReleaseNotes
import dev.pcoffline.meadow.update.UpdatePrompt
import dev.pcoffline.meadow.update.UpdateReminderWorker
import dev.pcoffline.meadow.update.UpdateState
import dev.pcoffline.meadow.update.Updater
import dev.pcoffline.meadow.update.Version
import dev.pcoffline.meadow.update.about
import kotlinx.coroutines.launch

/** What the update pop-up's buttons offer, from the update's progress. */
sealed interface UpdatePhase {
    /** Update, Remind me later and Dismiss. */
    data object Ready : UpdatePhase

    /** The last try failed: its [message], then the same buttons as [Ready]. */
    data class Failed(val message: String) : UpdatePhase

    /** Android must allow Meadow to install updates first. */
    data object NeedsPermission : UpdatePhase

    data class Downloading(val progress: Float) : UpdatePhase

    data object Installing : UpdatePhase
}

/**
 * Shows the update pop-up when Meadow opens and a new version is ready, and when [requested] by
 * the update notification. [UpdatePrompt] says when it may show. Debug builds don't show it as
 * they open, also when the daily check found a release: they can't install one, and the pop-up
 * would cover the screens that the end-to-end tests use.
 */
@Composable
fun UpdatePromptHost(
    requested: Boolean,
    onRequestHandled: () -> Unit,
    updater: Updater = AppGraph.updater,
    prompt: UpdatePrompt = remember { UpdatePrompt(AppGraph.store) },
    showOnOpen: Boolean = !BuildConfig.DEBUG,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by updater.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val upToDate = stringResource(R.string.settings_updates_current)
    // Turning the phone keeps the pop-up open: the update comes from [updater] again.
    var open by rememberSaveable { mutableStateOf(false) }
    var showing by remember { mutableStateOf(updater.state.value.about.takeIf { open }) }
    var needsPermission by rememberSaveable { mutableStateOf(false) }

    fun show(update: AvailableUpdate?) {
        showing = update
        open = update != null
    }

    suspend fun offer(fromNotification: Boolean) {
        if (showing != null || !(fromNotification || showOnOpen)) return
        val known = updater.state.value.takeUnless { it is UpdateState.Failed }?.about
        val update = known ?: run {
            val auto = AppGraph.store.autoUpdate.value
            if (!fromNotification && !(auto && prompt.shouldCheck())) return
            prompt.checked()
            updater.check()
        }
        if (update == null) {
            // Without this, a tap on the notification would seem to do nothing.
            if (fromNotification) {
                val why = (updater.state.value as? UpdateState.Failed)?.message ?: upToDate
                scope.launch { snackbar.showSnackbar(why) }
            }
            return
        }
        if (!prompt.mayShow(update.version.toString(), fromNotification)) return
        prompt.shown()
        show(update)
    }

    LifecycleStartEffect(Unit) {
        val job = scope.launch { offer(fromNotification = false) }
        onStopOrDispose { job.cancel() }
    }
    LaunchedEffect(requested) {
        if (!requested) return@LaunchedEffect
        // Handled after the offer: clearing the request first would cancel this effect, and the offer.
        offer(fromNotification = true)
        onRequestHandled()
    }

    val update = showing ?: return
    val phase = when (val s = state) {
        is UpdateState.Downloading -> UpdatePhase.Downloading(s.progress)
        is UpdateState.Installing -> UpdatePhase.Installing
        is UpdateState.Failed -> UpdatePhase.Failed(s.message)
        else -> if (needsPermission && !updater.canInstall()) UpdatePhase.NeedsPermission else UpdatePhase.Ready
    }
    val remindLater = {
        UpdateReminderWorker.schedule(context, update.version.toString())
        show(null)
    }
    UpdateDialog(
        update = update,
        phase = phase,
        onUpdate = { if (updater.canInstall()) updater.startInstall(update) else needsPermission = true },
        onRemindLater = remindLater,
        onDismiss = {
            prompt.dismiss(update.version.toString())
            show(null)
        },
        onAllow = {
            try {
                context.startActivity(updater.installPermissionIntent())
            } catch (_: ActivityNotFoundException) {
                needsPermission = false
            }
        },
        // During a download, Close hides the pop-up; the download goes on, and Settings shows it.
        onClose = { show(null) },
    )
}

/**
 * The update pop-up: the notes of each version that the phone missed, then what to do. Back and a tap outside work as Remind
 * me later, or as Close while the update downloads or installs. [picture] gives what Coil loads
 * for a highlight; the gallery and the stories give a picture of their own.
 */
@Composable
fun UpdateDialog(
    update: AvailableUpdate,
    phase: UpdatePhase,
    onUpdate: () -> Unit,
    onRemindLater: () -> Unit,
    onDismiss: () -> Unit,
    onAllow: () -> Unit,
    onClose: () -> Unit,
    picture: (Highlight) -> Any? = { it.pictureUrl },
) {
    val busy = phase is UpdatePhase.Downloading || phase is UpdatePhase.Installing || phase is UpdatePhase.NeedsPermission
    Dialog(
        onDismissRequest = if (busy) onClose else onRemindLater,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 24.dp).fillMaxWidth(),
        ) {
            Column {
                Text(
                    stringResource(R.string.notify_update_title, update.version.toString()),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp).semantics { heading() },
                )
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    NotesContent(update, picture)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Actions(phase, onUpdate, onRemindLater, onDismiss, onAllow, onClose)
                }
            }
        }
    }
}

/** The update's notes. With other missed versions, each version has a heading, newest first. */
@Composable
private fun NotesContent(update: AvailableUpdate, picture: (Highlight) -> Any?) {
    if (update.missed.isNotEmpty()) VersionHeading(update.version)
    ReleaseNotesContent(update.notes, update.releaseNotes, picture)
    update.missed.forEach {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        VersionHeading(it.version)
        ReleaseNotesContent(it.text, it.notes, picture)
    }
}

@Composable
private fun VersionHeading(version: Version) {
    Text(
        stringResource(R.string.update_version, version.toString()),
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun ReleaseNotesContent(text: String, notes: ReleaseNotes?, picture: (Highlight) -> Any?) {
    if (notes == null) {
        // A release from before Deliver wrote notes: the lines that Settings shows.
        if (text.isNotBlank()) Body(text)
        return
    }
    notes.overview?.let { Body(it) }
    notes.highlights.forEach { HighlightItem(it, picture(it)) }
    notes.sections.forEach { section ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(section.heading, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            section.items.forEach { Body("•  $it") }
        }
    }
}

@Composable
private fun HighlightItem(highlight: Highlight, model: Any?) {
    // A picture that can't load leaves the title alone.
    var failed by remember(model) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            highlight.title.trimEnd('.'),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.semantics { heading() },
        )
        if (model != null && !failed) {
            val shape = RoundedCornerShape(20.dp)
            AsyncImage(
                model = model,
                contentDescription = highlight.pictureDescription.ifBlank { null },
                // The whole picture, as wide as the pop-up.
                contentScale = ContentScale.FillWidth,
                onError = { failed = true },
                modifier = Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            )
        }
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Actions(
    phase: UpdatePhase,
    onUpdate: () -> Unit,
    onRemindLater: () -> Unit,
    onDismiss: () -> Unit,
    onAllow: () -> Unit,
    onClose: () -> Unit,
) {
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    when (phase) {
        UpdatePhase.Ready, is UpdatePhase.Failed -> {
            if (phase is UpdatePhase.Failed) ErrorNote(phase.message)
            Button(onClick = onUpdate, modifier = wide) { Text(stringResource(R.string.settings_updates_install)) }
            OutlinedButton(onClick = onRemindLater, modifier = wide) { Text(stringResource(R.string.update_remind_later)) }
            TextButton(onClick = onDismiss, modifier = wide) { Text(stringResource(R.string.update_dismiss)) }
        }
        UpdatePhase.NeedsPermission -> {
            Status(stringResource(R.string.settings_updates_allow))
            Button(onClick = onAllow, modifier = wide) { Text(stringResource(R.string.settings_updates_allow_button)) }
            TextButton(onClick = onClose, modifier = wide) { Text(stringResource(R.string.update_close)) }
        }
        is UpdatePhase.Downloading -> {
            Status(stringResource(R.string.settings_updates_downloading, (phase.progress * 100).toInt()))
            LinearProgressIndicator(progress = { phase.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            TextButton(onClick = onClose, modifier = wide) { Text(stringResource(R.string.update_close)) }
        }
        UpdatePhase.Installing -> {
            Status(stringResource(R.string.settings_updates_installing))
            TextButton(onClick = onClose, modifier = wide) { Text(stringResource(R.string.update_close)) }
        }
    }
}

@Composable
private fun Status(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

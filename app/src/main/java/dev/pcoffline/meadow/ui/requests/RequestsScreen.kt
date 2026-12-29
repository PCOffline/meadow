@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package dev.pcoffline.meadow.ui.requests

import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.OpenTime
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.data.RestReason
import dev.pcoffline.meadow.enforcement.AppBudget
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.pcoffline.meadow.ui.LocalCelebrate
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.ui.clockText
import dev.pcoffline.meadow.ui.components.AppIcon
import dev.pcoffline.meadow.ui.components.ErrorNote
import dev.pcoffline.meadow.ui.components.FlowerAvatar
import dev.pcoffline.meadow.ui.components.MeadowCard
import dev.pcoffline.meadow.ui.components.Pill
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.relativeTime
import dev.pcoffline.meadow.ui.rememberAction
import dev.pcoffline.meadow.ui.requestSummary
import kotlinx.coroutines.flow.flowOf

/** A change's rows follow the title, so the title names only the app. */
@Composable
private fun cardTitle(request: LimitRequest): String =
    if (request.type == RequestType.CHANGE_LIMIT) {
        stringResource(R.string.request_change_limit_title, request.appName ?: stringResource(R.string.request_an_app))
    } else {
        requestSummary(request)
    }

@Composable
fun RequestCard(
    request: LimitRequest,
    myUid: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    decide: suspend (id: String, approve: Boolean, note: String, minutes: Int?) -> Unit = { id, approve, note, minutes ->
        AppGraph.requests.decide(id, approve, note, minutes)
    },
) {
    val mine = request.requesterId == myUid
    // A Bumblebee's own copy: theirs to answer while it's waiting.
    val canDecide = !mine && request.status == RequestStatus.PENDING
    var deciding by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val action = rememberAction()
    val celebrate = LocalCelebrate.current
    val sentYes = stringResource(R.string.request_sent_yes)
    val sentNo = stringResource(R.string.request_sent_no)
    val withdrawn = stringResource(R.string.request_withdrawn)
    var askingAgain by rememberSaveable { mutableStateOf(false) }

    MeadowCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (request.packageName != null) AppIcon(request.packageName, size = 36.dp) else FlowerAvatar("💌", size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (mine) stringResource(R.string.request_you_asked) else stringResource(R.string.request_they_ask, request.requesterName),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(cardTitle(request).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleMedium)
            }
            StatusPill(request.status)
        }
        if (request.type == RequestType.CHANGE_LIMIT) {
            val res = LocalResources.current
            val lines = remember(request, res) { res.limitLines(request.proposed, request.previous) }
            HorizontalDivider(Modifier.padding(top = 10.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            WeekIfApproved(request.proposed, request.previous, lines)
            LimitLines(lines, Modifier.padding(top = 8.dp), foldSame = request.previous != null)
        }
        request.open?.let { open -> OpenRules(open, Modifier.padding(top = 6.dp)) }
        usageText(request)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        if (request.message.isNotBlank()) {
            Text(stringResource(R.string.quoted, request.message), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
        if (!compact) {
            Text(
                relativeTime(request.createdAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        val decider = request.decidedByName
        val answered = request.status == RequestStatus.APPROVED || request.status == RequestStatus.DENIED
        val outcome = when {
            !answered -> null
            mine && decider != null -> {
                val note = request.decisionNote?.takeIf { it.isNotBlank() }
                val answer = stringResource(if (request.status == RequestStatus.APPROVED) R.string.request_decided_yes else R.string.request_decided_no, decider)
                if (note != null) stringResource(R.string.request_decided_with_note, answer, note) else answer
            }
            mine -> null
            // Who else answered stays private; only that someone did.
            request.myDecision == null -> stringResource(R.string.request_answered_by_other)
            request.myDecision == "yes" -> stringResource(R.string.request_you_said_yes)
            else -> stringResource(R.string.request_you_said_no)
        }
        if (outcome != null) {
            Text(
                outcome,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        // While the answer's dialog is open, the dialog says it.
        ErrorNote(action.error.takeIf { deciding == null }, Modifier.padding(top = 8.dp))
        if (canDecide) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { deciding = true }, enabled = !action.busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.request_say_yes))
                }
                OutlinedButton(onClick = { deciding = false }, enabled = !action.busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.request_not_today))
                }
            }
        }
        if (mine && request.status == RequestStatus.PENDING) {
            TextButton(
                onClick = { action.run(successMessage = withdrawn) { AppGraph.requests.cancel(request.id) } },
                enabled = !action.busy,
                modifier = Modifier.padding(top = 4.dp),
            ) { Text(stringResource(R.string.request_withdraw)) }
        }
        // Nobody answered in time: the same question again, ready to send or change.
        if (mine && request.status == RequestStatus.EXPIRED && (request.type == RequestType.EXTRA_TIME || request.open != null) && request.packageName != null) {
            TextButton(onClick = { askingAgain = true }, modifier = Modifier.padding(top = 4.dp)) {
                Text(stringResource(R.string.request_ask_again))
            }
        }
    }

    if (askingAgain) {
        AskForTimeDialog(
            request.packageName,
            onDismiss = { askingAgain = false },
            // For a time to come, only its hours are the same again: now keeps its usual start.
            initialMinutes = if (request.open == null) request.minutes else DEFAULT_ASK,
            initialMessage = request.message,
            initialOpen = request.open,
        )
    }
    // It closes once the answer is sent, so a failed one keeps the note and the time.
    deciding?.takeIf { canDecide }?.let { approve ->
        DecideDialog(request, approve, action.busy, action.error, onDismiss = { deciding = null }) { note, minutes ->
            action.run(
                successMessage = if (approve) sentYes else sentNo,
                onSuccess = {
                    deciding = null
                    if (approve) celebrate()
                },
            ) { decide(request.id, approve, note, minutes) }
        }
    }
}

/** What holds the app back in a time to come: its own total and breaks, or nothing. */
@Composable
private fun OpenRules(open: OpenTime, modifier: Modifier = Modifier) {
    val lines = listOfNotNull(
        open.totalMinutes?.let { stringResource(R.string.request_open_total, minutesText(it)) },
        open.breaks?.let { stringResource(R.string.request_open_breaks, minutesText(it.afterMinutes), minutesText(it.restMinutes)) },
    ).ifEmpty { listOf(stringResource(R.string.request_open_free)) }
    Column(modifier) { lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
}

/** The shorter times that a Bumblebee can give for a time to come of [minutes], and all of it. */
private fun shorterTimes(minutes: Int): List<Int> =
    listOf(30, 60, 120, 180, 240, 360, 480, 720).filter { it < minutes }.takeLast(3) + minutes

/** How the day stood when they asked: "Used 45m of 1h today". */
@Composable
private fun usageText(request: LimitRequest): String? {
    val used = request.usedMinutes ?: return null
    val allowed = request.allowedMinutes?.takeIf { it > 0 }
    return if (allowed != null) stringResource(R.string.request_usage, minutesText(used), minutesText(allowed))
    else stringResource(R.string.request_usage_no_allowance, minutesText(used))
}

@Composable
private fun StatusPill(status: RequestStatus) {
    val scheme = MaterialTheme.colorScheme
    when (status) {
        RequestStatus.PENDING -> Pill(stringResource(R.string.request_status_waiting), scheme.tertiaryContainer)
        RequestStatus.APPROVED -> Pill(stringResource(R.string.request_status_yes), scheme.primaryContainer)
        RequestStatus.DENIED -> Pill(stringResource(R.string.request_status_no), scheme.secondaryContainer)
        RequestStatus.CANCELLED -> Pill(stringResource(R.string.request_status_withdrawn), scheme.surfaceVariant)
        RequestStatus.EXPIRED -> Pill(stringResource(R.string.request_status_expired), scheme.surfaceVariant)
    }
}

@Composable
private fun DecideDialog(
    request: LimitRequest,
    approve: Boolean,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, Int?) -> Unit,
) {
    var note by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableIntStateOf(request.minutes) }
    val open = request.open
    val timed = request.type == RequestType.EXTRA_TIME || open != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (approve) stringResource(R.string.request_decide_yes_title, request.requesterName)
                else stringResource(R.string.request_decide_no_title),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // First, so a failed answer is seen even with the keyboard over the bottom.
                ErrorNote(error)
                Text(requestSummary(request).replaceFirstChar { it.uppercase() })
                open?.let { OpenRules(it) }
                usageText(request)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (approve && timed) {
                    Text(stringResource(R.string.request_decide_less), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val choices = if (open != null) shorterTimes(request.minutes) else listOf(5, 10, 15, 30, 60).filter { it < request.minutes } + request.minutes
                        choices.forEach {
                            val label = if (open != null) stringResource(R.string.request_decide_until, clockText(open.copy(minutes = it).to)) else minutesText(it)
                            FilterChip(selected = minutes == it, onClick = { minutes = it }, label = { Text(label) })
                        }
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(200) },
                    label = { Text(stringResource(R.string.request_decide_note)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(note, if (approve && timed) minutes else null) }, enabled = !busy) {
                Text(stringResource(if (approve) R.string.request_say_yes else R.string.action_send))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_back)) } },
    )
}

/**
 * Lets someone ask their Bumblebees for extra minutes on a limited app, starting from
 * [initialMinutes] and [initialMessage]. The ask is for what rests the app ([AppBudget.askReasons]),
 * so each place that opens it asks for the same (#254). The app's [budget] is read from the
 * engine unless it is given: the rest screen gives the one that it shows. Later asks to open the
 * app in a time to come instead; with [initialOpen] the dialog starts there, with that time's hours.
 */
@Composable
fun AskForTimeDialog(
    packageName: String?,
    onDismiss: () -> Unit,
    initialMinutes: Int = DEFAULT_ASK,
    initialMessage: String = "",
    initialOpen: OpenTime? = null,
    budget: AppBudget? = null,
) {
    val now = LocalNow.current()
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    var later by rememberSaveable { mutableStateOf(initialOpen != null) }
    var draft by rememberSaveable(stateSaver = LaterDraft.Saver) { mutableStateOf(LaterDraft.starting(now, is24, initialOpen)) }
    val grants by AppGraph.store.grants.collectAsStateWithLifecycle()
    val limits by AppGraph.store.limits.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf(packageName ?: limits.firstOrNull()?.packageName) }
    var minutes by rememberSaveable { mutableIntStateOf(initialMinutes) }
    var message by rememberSaveable { mutableStateOf(initialMessage) }
    val picks = rememberBeePicks()
    val action = rememberAction()
    // Limits may arrive after the dialog opens, so fall back to the first one once they do.
    val limit: AppLimit? = limits.firstOrNull { it.packageName == selected } ?: limits.firstOrNull().takeIf { packageName == null }
    val asked = stringResource(R.string.ask_sent)
    // One open question per app, for now and for later: say so now rather than after they've written it.
    val pendingFlow = remember(limit?.packageName, later) { limit?.packageName?.let { pendingRequestFor(it, later) } ?: flowOf(null) }
    val waiting by pendingFlow.collectAsStateWithLifecycle(null)
    // Read off the main thread: a budget can read the usage log.
    val read by produceState(budget?.let(::BudgetRead), limit?.packageName, budget) {
        if (budget == null) {
            value = null
            value = BudgetRead(limit?.packageName?.let { pkg -> withContext(Dispatchers.IO) { runCatching { AppGraph.engine.budget(pkg) }.getOrNull() } })
        }
    }
    val reasons = read?.budget?.askReasons.orEmpty()
    val approved = grants.filter { it.packageName == limit?.packageName }.mapNotNull { it.open }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (later) R.string.ask_title_later else askTitle(reasons.firstOrNull()))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (packageName == null) {
                    if (limits.isEmpty()) Text(stringResource(R.string.ask_no_limits))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        limits.forEach {
                            FilterChip(selected = limit?.packageName == it.packageName, onClick = { selected = it.packageName }, label = { Text(it.appName) })
                        }
                    }
                }
                if (waiting != null && limit != null) {
                    Text(
                        stringResource(R.string.ask_pending, limit.appName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !later, onClick = { later = false }, label = { Text(stringResource(R.string.ask_when_now)) })
                    FilterChip(selected = later, onClick = { later = true }, label = { Text(stringResource(R.string.ask_when_later)) })
                }
                if (later) {
                    OpenLaterForm(draft, limit?.appName.orEmpty(), approved) { draft = it }
                } else {
                    Text(stringResource(askHowMuch(reasons.firstOrNull())), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 15, 30, 60).forEach {
                            FilterChip(selected = minutes == it, onClick = { minutes = it }, label = { Text(minutesText(it)) })
                        }
                    }
                }
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(280) },
                    label = { Text(stringResource(R.string.ask_why)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                BumblebeePicker(picks)
                ErrorNote(action.error)
            }
        },
        confirmButton = {
            TextButton(
                // For now, sent once the reason is known, so that a yes opens the app.
                enabled = limit != null && waiting == null && !action.busy &&
                    if (later) draft.problem(is24, now, approved) == null else read != null,
                onClick = {
                    val l = limit ?: return@TextButton
                    action.run(successMessage = asked, onSuccess = onDismiss) {
                        if (later) AppGraph.requests.create(
                            type = RequestType.OPEN_LATER,
                            message = message,
                            packageName = l.packageName,
                            appName = l.appName,
                            open = draft.open(is24),
                            approverIds = BeePicks.commit(picks.value),
                        ) else AppGraph.requests.create(
                            type = RequestType.EXTRA_TIME,
                            message = message,
                            packageName = l.packageName,
                            appName = l.appName,
                            minutes = minutes,
                            approverIds = BeePicks.commit(picks.value),
                            reasons = reasons,
                            cap = read?.budget?.cap,
                        )
                    }
                },
            ) { Text(stringResource(if (action.busy) R.string.ask_sending else R.string.action_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The ask's title, by why the app rests (#254). */
internal fun askTitle(reason: RestReason?): Int = when (reason) {
    RestReason.DAY -> R.string.ask_title_day
    RestReason.WEEK -> R.string.ask_title_week
    RestReason.HOURS -> R.string.ask_title_hours
    RestReason.CAP -> R.string.ask_title_cap
    RestReason.BREAK -> R.string.ask_title_break
    null -> R.string.ask_title
}

/** The ask's question about the time: an app opened outside its hours or during a break is open for a while. */
private fun askHowMuch(reason: RestReason?): Int = when (reason) {
    RestReason.HOURS -> R.string.ask_how_long
    RestReason.BREAK -> R.string.ask_open_for
    else -> R.string.ask_how_much
}

/** The minutes that an ask for now starts with. */
private const val DEFAULT_ASK = 15

/** An app's budget as the ask read it: null when it has none, such as an app that is never limited. */
private class BudgetRead(val budget: AppBudget?)

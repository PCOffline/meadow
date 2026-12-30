package dev.pcoffline.meadow.ui.requests

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.ViewModel
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.ui.LocalCelebrate
import dev.pcoffline.meadow.ui.LocalSnackbar
import dev.pcoffline.meadow.ui.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** A Bumblebee's answer to [request], as they wrote it. [minutes] is null when no time is given. */
internal data class Answer(val request: LimitRequest, val approve: Boolean, val note: String, val minutes: Int?)

/** An answer that wasn't sent, and why. */
internal data class FailedAnswer(val answer: Answer, val cause: Exception)

/**
 * The answers on their way to the server. An answer's dialog closes at once, so the answer is kept
 * here and not by its card: the person can leave the screen, or turn the phone, before it is sent.
 */
internal class SentAnswers(
    private val decide: suspend (Answer) -> Unit = { AppGraph.requests.decide(it.request.id, it.approve, it.note, it.minutes) },
) : ViewModel() {
    private val sending = mutableStateListOf<String>()
    private val failures = mutableStateListOf<FailedAnswer>()
    private val arrived = Channel<Answer>(Channel.UNLIMITED)

    /** The oldest answer that wasn't sent. */
    val failed: FailedAnswer? get() = failures.firstOrNull()

    /** Each answer once it is sent. */
    val sent = arrived.receiveAsFlow()

    fun isSending(requestId: String): Boolean = requestId in sending

    fun send(answer: Answer) {
        val id = answer.request.id
        if (isSending(id)) return
        sending += id
        drop(id)
        AppGraph.scope.launch(Dispatchers.Main.immediate) {
            try {
                decide(answer)
                arrived.send(answer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Meadow", "Answer failed", e)
                failures += FailedAnswer(answer, e)
            } finally {
                sending -= id
            }
        }
    }

    /** Forgets the failed answer to [requestId]: the person went back, or the request needs no answer now. */
    fun drop(requestId: String) {
        failures.removeAll { it.answer.request.id == requestId }
    }
}

internal val LocalSentAnswers = staticCompositionLocalOf { SentAnswers() }

/** Says when an answer is sent, and opens its dialog again, as the person left it, when it isn't. */
@Composable
internal fun SentAnswersHost(answers: SentAnswers) {
    val snackbar = LocalSnackbar.current
    val celebrate = LocalCelebrate.current
    val res = LocalResources.current
    LaunchedEffect(answers, snackbar) {
        answers.sent.collect { answer ->
            launch { snackbar.showSnackbar(res.getString(if (answer.approve) R.string.request_sent_yes else R.string.request_sent_no)) }
            if (answer.approve) celebrate()
        }
    }
    answers.failed?.let { (answer, cause) ->
        key(answer.request.id) {
            DecideDialog(
                answer.request,
                answer.approve,
                onDismiss = { answers.drop(answer.request.id) },
                error = cause.friendlyMessage(LocalContext.current),
                initialNote = answer.note,
                initialMinutes = answer.minutes ?: answer.request.minutes,
                onConfirm = answers::send,
            )
        }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.minutesText
import dev.pcoffline.meadow.ui.requests.LocalSentAnswers
import dev.pcoffline.meadow.ui.requests.RequestCard
import dev.pcoffline.meadow.ui.requests.SentAnswers
import dev.pcoffline.meadow.ui.requests.SentAnswersHost
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test

/** An answer goes in the background. One that can't be sent opens its dialog again, with the note and the time. */
class AnswerKeepsNoteStory : Story("A failed answer keeps your note") {
    private var reply = CompletableDeferred<Unit>()

    private fun text(id: Int) = compose.activity.getString(id)
    private fun inDialog(words: String) = compose.onNode(hasText(words) and hasAnyAncestor(isDialog()))

    @Test
    fun story() {
        val ask = DemoGarden.askFromAna.copy(minutes = 30)
        val answers = SentAnswers { reply.await() }
        show(firstCaption = "Ana asks for more time.") {
            CompositionLocalProvider(LocalSentAnswers provides answers) {
                Box(Modifier.statusBarsPadding().padding(20.dp)) { RequestCard(ask, DemoGarden.robin.uid) }
                SentAnswersHost(answers)
            }
        }
        step("Approve, with less time and a note.") {
            compose.onNodeWithText(text(R.string.request_say_yes)).performClick()
            inDialog(compose.activity.resources.minutesText(15)).performClick()
            compose.onNode(hasSetTextAction()).performTextInput("Enjoy the video")
        }
        step("The dialog closes at once, and the answer goes in the background.") {
            inDialog(text(R.string.request_say_yes)).performClick()
        }
        step("The answer can't be sent. The dialog opens again and says so, with the same time and note.") {
            reply.completeExceptionally(IllegalStateException("no connection"))
        }
        step("Approve again. This time the answer is sent.") {
            reply = CompletableDeferred(Unit)
            inDialog(text(R.string.request_say_yes)).performClick()
        }
    }
}

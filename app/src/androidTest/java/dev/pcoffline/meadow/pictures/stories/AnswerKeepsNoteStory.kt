package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Test

/** An answer to a request that can't be sent: the note and the time stay, ready to send again. */
class AnswerKeepsNoteStory : Story("A failed answer keeps your note") {
    private var works = false

    private fun text(id: Int) = compose.activity.getString(id)
    private fun inDialog(words: String) = compose.onNode(hasText(words) and hasAnyAncestor(isDialog()))

    @Test
    fun story() {
        val ask = DemoGarden.askFromAna.copy(minutes = 30)
        show(firstCaption = "Ana asks for more time.") {
            Box(Modifier.statusBarsPadding().padding(20.dp)) {
                RequestCard(ask, DemoGarden.robin.uid, decide = { _, _, _, _ -> if (!works) error("no connection") })
            }
        }
        step("Approve, with less time and a note.") {
            compose.onNodeWithText(text(R.string.request_say_yes)).performClick()
            inDialog(compose.activity.resources.minutesText(15)).performClick()
            compose.onNode(hasSetTextAction()).performTextInput("Enjoy the video")
        }
        step("The answer can't be sent. The dialog says so, and keeps the time and the note.") {
            inDialog(text(R.string.request_say_yes)).performClick()
        }
        step("Approve again: the answer goes, and the dialog closes.") {
            works = true
            inDialog(text(R.string.request_say_yes)).performClick()
        }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.ActionState
import dev.pcoffline.meadow.ui.chat.ChatContent
import dev.pcoffline.meadow.ui.circle.People
import dev.pcoffline.meadow.ui.circle.PeopleContent
import dev.pcoffline.meadow.ui.rememberAction
import dev.pcoffline.meadow.ui.requests.RequestCard
import org.junit.Test

/** A message that fails after its person has left the chat says so, and waits in the chat's box. */
class UnsentMessageStory : Story("A message that didn't send waits in its chat") {
    private var inChat by mutableStateOf(true)
    private var unsent by mutableStateOf<String?>(null)
    private lateinit var action: ActionState

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    @Test
    fun story() {
        show(firstCaption = "Robin opens the chat with Maya.") {
            action = rememberAction()
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                if (inChat) {
                    ChatContent(
                        DemoGarden.robin, DemoGarden.chat, DemoGarden.messages,
                        unsent = unsent, onUnsentBack = { unsent = null },
                        requestCard = { _, _ -> RequestCard(DemoGarden.request, DemoGarden.robin.uid, Modifier.padding(horizontal = 12.dp)) },
                    )
                } else {
                    PeopleContent(DemoGarden.robin, People(bumblebees = DemoGarden.people.bumblebees, chats = DemoGarden.people.chats))
                }
            }
        }
        step("Robin types a message.") { compose.onNode(hasSetTextAction()).performTextInput("See you tomorrow") }
        step("Robin sends the message and leaves the chat. The message fails, and Meadow says so.") {
            compose.onNodeWithContentDescription(text(R.string.action_send)).performClick()
            compose.runOnIdle {
                inChat = false
                action.toast(text(R.string.chat_not_sent, DemoGarden.maya.displayName))
            }
        }
        step("Robin opens the chat again. The message is back in the box.") {
            compose.runOnIdle {
                unsent = "See you tomorrow"
                inChat = true
            }
        }
        step("Robin pastes a text of more than 2,000 letters. The box takes the first 2,000.") {
            compose.onNode(hasSetTextAction()).performTextReplacement("The meadow is quiet this morning. ".repeat(80))
        }
    }
}

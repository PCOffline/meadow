package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import dev.pcoffline.meadow.ui.requests.RequestCard
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test

/**
 * In a chat, the menu by a Bumblebee's name waits while Keep or Remove runs. Its items show greyed
 * out until the answer comes, so a tap is never lost without a sign.
 */
class KeepWaitsStory : Story("The chat menu waits while Keep as Bumblebee runs") {
    private fun text(id: Int) = compose.activity.getString(id)

    private val maya = DemoGarden.maya.uid
    private val leaving = DemoGarden.robin.copy(pendingRemovals = mapOf(maya to System.currentTimeMillis() + 3_600_000))
    private var profile by mutableStateOf(leaving)
    private val answer = CompletableDeferred<Unit>()

    @Test
    fun story() {
        show(firstCaption = "Maya leaves in a day. The chat with her opens.") {
            Box(Modifier.statusBarsPadding()) {
                ChatContent(
                    profile, DemoGarden.chat, DemoGarden.messages,
                    removeBee = {}, keepBee = { answer.await() },
                    requestCard = { _, _ -> RequestCard(DemoGarden.request, DemoGarden.robin.uid, Modifier.padding(horizontal = 12.dp)) },
                )
            }
        }
        val more = compose.onNodeWithContentDescription(text(R.string.action_more))
        step("The menu offers Keep as Bumblebee.") { more.performClick() }
        step("Tap Keep as Bumblebee. The menu closes, and Meadow waits for the answer.") {
            compose.onNodeWithText(text(R.string.chat_keep_bee)).performClick()
        }
        step("Until the answer comes, Keep as Bumblebee is greyed out.") { more.performClick() }
        step("Maya shows as staying before the answer. Remove as Bumblebee is greyed out too.") { profile = DemoGarden.robin }
        step("The answer comes. Remove as Bumblebee works again.") { answer.complete(Unit) }
    }
}

package dev.pcoffline.meadow.pictures.stories

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.SealedText
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import org.junit.Test

/** An encrypted chat loads before its messages. It opens at the latest one, not where encryption starts. */
class EncryptedChatOpensAtLatestStory : Story("An encrypted chat opens at its latest message") {
    private val key = "A".repeat(43) + "="
    private val robin = DemoGarden.robin
    private val maya = DemoGarden.maya

    @Test
    fun story() {
        val chat = DemoGarden.chat.copy(
            keys = mapOf(robin.uid to key, maya.uid to key),
            lastReadMillis = mapOf(robin.uid to Long.MAX_VALUE),
        )
        val all = (1..40).map { i ->
            ChatMessage("m$i", if (i % 2 == 0) maya.uid else robin.uid, "Message $i", MessageKind.TEXT, null, i * 60_000L, pending = false)
                // Encryption starts at message 11.
                .let { if (i > 10) it.copy(sealed = SealedText("c2VhbGVk", key, key)) else it }
        }
        var messages by mutableStateOf(emptyList<ChatMessage>())
        show(firstCaption = "The chat is open, and its messages still load.") { ChatContent(robin, chat, messages) }
        step("The messages load. The chat shows the latest one, \"Message 40\".") { messages = all }
    }
}

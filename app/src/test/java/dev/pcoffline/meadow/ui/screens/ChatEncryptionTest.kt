package dev.pcoffline.meadow.ui.screens

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.ChatPicture
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.SealedText
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * An end-to-end encrypted chat (#256): a line where encryption starts, and words this phone
 * can't open. Older words carry no mark.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ChatEncryptionTest : ScreenTest() {
    private val robin = DemoGarden.robin
    private val maya = DemoGarden.maya
    private val now = System.currentTimeMillis()
    private val key = "A".repeat(43) + "="
    private val encrypted = DemoGarden.chat.copy(keys = mapOf(robin.uid to key, maya.uid to key))

    private fun plain(id: String, text: String, from: String = maya.uid, kind: MessageKind = MessageKind.TEXT) =
        ChatMessage(id, from, text, kind, null, now - 60_000L * (10 - id.last().digitToInt()), pending = false)

    private fun sealed(id: String, text: String, unreadable: Boolean = false) =
        plain(id, if (unreadable) "" else text).copy(sealed = SealedText("c2VhbGVk", key, key), unreadable = unreadable)

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun top(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test
    fun `the line shows once, between the older words and the first encrypted ones`() {
        show {
            ChatContent(
                robin, encrypted,
                listOf(plain("m1", "How was the weekend?"), plain("m2", "Great!", from = robin.uid), sealed("m3", "Proud of you"), sealed("m4", "Thanks")),
                requestCard = { _, _ -> Text("") },
            )
        }
        compose.waitForIdle()
        val line = text(R.string.chat_encrypted_line)
        assertEquals(1, count(line))
        assertTrue(top("Great!") < top(line))
        assertTrue(top(line) < top("Proud of you"))
        // The older words carry no mark.
        assertEquals(0, count("Not encrypted"))
        assertAccessible()
    }

    @Test
    fun `a chat that encrypts but has no encrypted words yet shows the line below the last message`() {
        show { ChatContent(robin, encrypted, listOf(plain("m1", "Hi"), plain("m2", "Hello", from = robin.uid))) }
        compose.waitForIdle()
        val line = text(R.string.chat_encrypted_line)
        assertEquals(1, count(line))
        assertTrue(top("Hello") < top(line))
    }

    @Test
    fun `an encrypted chat that loads before its messages opens at the latest one`() {
        var messages by mutableStateOf(emptyList<ChatMessage>())
        show { ChatContent(robin, encrypted.copy(lastReadMillis = mapOf(robin.uid to Long.MAX_VALUE)), messages) }
        compose.waitForIdle()
        assertEquals(1, count(text(R.string.chat_encrypted_line)))
        messages = (1..10).map { plain("m$it", "Older $it") } + (11..50).map { sealed("m$it", "Message $it") }
        compose.waitForIdle()
        compose.onNodeWithText("Message 50").assertIsDisplayed()
        // The line is far above, where encryption starts.
        assertEquals(0, count(text(R.string.chat_encrypted_line)))
    }

    @Test
    fun `a chat that doesn't encrypt yet looks as before`() {
        show { ChatContent(robin, DemoGarden.chat, listOf(plain("m1", "Hi"), plain("m2", "Hello", from = robin.uid))) }
        compose.waitForIdle()
        assertEquals(0, count(text(R.string.chat_encrypted_line)))
    }

    @Test
    fun `an encrypted picture shows as a picture, and one this phone can't open says so`() {
        val photo = plain("m1", "", kind = MessageKind.IMAGE).copy(picture = ChatPicture("chats/c/maya/aaaaaaaa.jpg", 800, 600, gif = false))
        show {
            ChatContent(
                robin, encrypted,
                listOf(
                    photo,
                    photo.copy(id = "m2", sealed = SealedText("c2VhbGVk", key, key), picture = photo.picture?.copy(path = "chats/c/maya/bbbbbbbb.jpg", key = key)),
                    photo.copy(id = "m3", sealed = SealedText("c2VhbGVk", key, key), unreadable = true, picture = photo.picture?.copy(path = "chats/c/maya/cccccccc.jpg")),
                ),
                pictureFile = { null },
            )
        }
        compose.waitForIdle()
        // The plain photo and the encrypted one both show as pictures (here, already gone).
        assertEquals(2, count(text(R.string.chat_picture_gone)))
        assertEquals(1, count(text(R.string.chat_cant_open)))
        assertEquals(1, count(text(R.string.chat_encrypted_line)))
        assertAccessible()
    }

    @Test
    fun `words this phone can't open say so`() {
        show { ChatContent(robin, encrypted, listOf(plain("m1", "Hi"), sealed("m2", "Proud of you", unreadable = true))) }
        compose.waitForIdle()
        assertEquals(1, count(text(R.string.chat_cant_open)))
        assertEquals(0, count("Proud of you"))
        assertAccessible()
    }
}

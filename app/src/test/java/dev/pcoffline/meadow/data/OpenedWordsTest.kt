package dev.pcoffline.meadow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The encrypted messages of a chat are opened once each, not again for every new message. */
class OpenedWordsTest {
    private val robin = ChatSeal.newIdentity()
    private val maya = ChatSeal.newIdentity()
    private val opened = mutableListOf<String>()
    private val words = OpenedWords(CHAT) { mine, sealed, chatId, senderId ->
        ChatSeal.open(mine, sealed, chatId, senderId).also { opened += it ?: "locked" }
    }

    private fun message(id: String, text: String): ChatMessage {
        val sealed = ChatSeal.seal(maya, checkNotNull(ChatSeal.publicKey(robin.publicText)), CHAT, "maya", text)
        return ChatMessage(id, "maya", "", MessageKind.TEXT, null, 1_000L, pending = false, sealed = sealed)
    }

    @Test
    fun `a message is opened once, however often it arrives`() {
        val first = message("m1", "Hello")
        assertEquals("Hello", words.open(first, robin).text)
        val second = message("m2", "Proud of you")
        assertEquals(listOf("Hello", "Proud of you"), listOf(first, second).map { words.open(it, robin).text })
        assertEquals(listOf("Hello", "Proud of you"), opened)
    }

    @Test
    fun `another key, or another text under the same id, is opened anew`() {
        val hello = message("m1", "Hello")
        assertTrue(words.open(hello, null).unreadable)
        assertFalse(words.open(hello, robin).unreadable)
        assertTrue(words.open(hello, ChatSeal.newIdentity()).unreadable)
        assertEquals("Hello", words.open(hello, robin).text)
        assertEquals("Changed", words.open(message("m1", "Changed"), robin).text)
    }

    @Test
    fun `a plain message stays as it is`() {
        val plain = ChatMessage("m1", "maya", "Hi", MessageKind.TEXT, null, 1_000L, pending = false)
        assertEquals(plain, words.open(plain, robin))
        assertTrue(opened.isEmpty())
    }

    private companion object {
        const val CHAT = "maya_robin"
    }
}

package dev.pcoffline.meadow.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** End-to-end encryption of chat words (#256): only the two people in a chat open them. */
class ChatSealTest {
    private val robin = ChatSeal.newIdentity()
    private val bee = ChatSeal.newIdentity()
    private val chatId = "bee_robin"

    @Test
    fun `both people open the words, and the stored message holds no words`() {
        val sealed = ChatSeal.seal(robin, bee.public, chatId, "robin", "Proud of you 🌸")
        assertTrue("Proud" !in sealed.sealed)
        assertEquals(robin.publicText, sealed.from)
        assertEquals(bee.publicText, sealed.to)
        assertEquals("Proud of you 🌸", ChatSeal.open(bee, sealed, chatId, "robin"))
        assertEquals("Proud of you 🌸", ChatSeal.open(robin, sealed, chatId, "robin"))
    }

    @Test
    fun `the two get the same chat key, and each chat has its own`() {
        assertArrayEquals(ChatSeal.chatKey(robin, bee.public, chatId), ChatSeal.chatKey(bee, robin.public, chatId))
        assertNotEquals(ChatSeal.chatKey(robin, bee.public, chatId).toList(), ChatSeal.chatKey(robin, bee.public, "bee_sam").toList())
    }

    @Test
    fun `each message gets a new nonce`() {
        val first = ChatSeal.seal(robin, bee.public, chatId, "robin", "Hi")
        val second = ChatSeal.seal(robin, bee.public, chatId, "robin", "Hi")
        assertNotEquals(first.sealed, second.sealed)
    }

    @Test
    fun `a third key opens nothing`() {
        val sealed = ChatSeal.seal(robin, bee.public, chatId, "robin", "Hi")
        assertNull(ChatSeal.open(ChatSeal.newIdentity(), sealed, chatId, "robin"))
    }

    @Test
    fun `words moved to another chat, given to the other sender or changed don't open`() {
        val sealed = ChatSeal.seal(robin, bee.public, chatId, "robin", "Hi")
        assertNull(ChatSeal.open(bee, sealed, "bee_sam", "robin"))
        assertNull(ChatSeal.open(bee, sealed, chatId, "bee"))
        val bytes = ChatSeal.decode(sealed.sealed)!!
        bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
        assertNull(ChatSeal.open(bee, sealed.copy(sealed = ChatSeal.encode(bytes)), chatId, "robin"))
        assertNull(ChatSeal.open(bee, sealed.copy(sealed = "not base64!"), chatId, "robin"))
    }

    @Test
    fun `after Robin starts with a new key, Bee still opens the words sent before`() {
        val before = ChatSeal.seal(robin, bee.public, chatId, "robin", "Before")
        val newRobin = ChatSeal.newIdentity()
        val after = ChatSeal.seal(bee, newRobin.public, chatId, "bee", "After")
        assertEquals("Before", ChatSeal.open(bee, before, chatId, "robin"))
        assertNull(ChatSeal.open(newRobin, before, chatId, "robin"))
        assertEquals("After", ChatSeal.open(newRobin, after, chatId, "bee"))
    }

    @Test
    fun `only a 32-byte key in Base64 counts as a public key`() {
        assertEquals(ChatSeal.KEY_TEXT_LENGTH, robin.publicText.length)
        assertArrayEquals(robin.public, ChatSeal.publicKey(robin.publicText))
        assertNull(ChatSeal.publicKey(null))
        assertNull(ChatSeal.publicKey(ChatSeal.encode(ByteArray(16))))
        assertNull(ChatSeal.publicKey("not base64!"))
    }

    @Test
    fun `a picture opens only with its own key, at its own path`() {
        val key = ChatSeal.newPictureKey()
        val photo = byteArrayOf(1, 2, 3, 4, 5)
        val path = "chats/bee_robin/robin/abcdefgh12.jpg"
        val sealed = ChatSeal.sealPicture(key, photo, path)
        assertTrue(photo.toList() !in sealed.toList().windowed(photo.size))
        assertArrayEquals(photo, ChatSeal.openPicture(key, sealed, path))
        assertNull(ChatSeal.openPicture(ChatSeal.newPictureKey(), sealed, path))
        assertNull(ChatSeal.openPicture(key, sealed, "chats/bee_robin/bee/abcdefgh12.jpg"))
        assertNotEquals(key.toList(), ChatSeal.newPictureKey().toList())
    }

    @Test
    fun `a chat push gets its words opened into its body`() {
        val sealed = ChatSeal.seal(robin, bee.public, chatId, "robin", "x".repeat(400))
        val push = mapOf(
            "type" to "chat", "chatId" to chatId, "title" to "🌼 Robin", "body" to "New message",
            "sealed" to sealed.sealed, "keyFrom" to sealed.from, "keyTo" to sealed.to, "senderId" to "robin", "to" to "bee",
        )
        assertEquals("x".repeat(300), ChatSeal.openPush(push, bee)["body"])
        // Without the key, or with another one, the server's words stay.
        assertEquals("New message", ChatSeal.openPush(push, null)["body"])
        assertEquals("New message", ChatSeal.openPush(push, ChatSeal.newIdentity())["body"])
        val plain = mapOf("type" to "chat", "body" to "Hi")
        assertEquals(plain, ChatSeal.openPush(plain, bee))
    }
}

/** The data export opens encrypted words on the phone (#256), which alone can. */
class ExportOpenedChatsTest {
    @Test
    fun `an export gives each encrypted message that the phone can open its words`() {
        val robin = ChatSeal.newIdentity()
        val bee = ChatSeal.newIdentity()
        val sealed = ChatSeal.seal(bee, robin.public, "bee_robin", "bee", "Proud of you")
        val lost = ChatSeal.seal(bee, ChatSeal.newIdentity().public, "bee_robin", "bee", "Gone")
        val export = kotlinx.serialization.json.Json.parseToJsonElement(
            """{ "profile": {}, "conversations": [ { "id": "bee_robin", "messages": [
                { "senderId": "bee", "kind": "text", "text": "Hi" },
                { "senderId": "bee", "kind": "text", "sealed": "${sealed.sealed}", "from": "${sealed.from}", "to": "${sealed.to}" },
                { "senderId": "bee", "kind": "text", "sealed": "${lost.sealed}", "from": "${lost.from}", "to": "${lost.to}" }
            ] } ] }""",
        )
        val opened = ProfileRepository.openedChats(export, robin).toString()
        assertTrue(""""text":"Proud of you"""" in opened)
        assertTrue(""""text":"Hi"""" in opened)
        assertTrue("Gone" !in opened)
        // The encrypted words stay too, as the server holds them.
        assertTrue(sealed.sealed in opened)
        assertEquals(export, ProfileRepository.openedChats(export, null))
    }

    @Test
    fun `an export opens the key of each encrypted picture, and gives the picture no words`() {
        val robin = ChatSeal.newIdentity()
        val bee = ChatSeal.newIdentity()
        val key = ChatSeal.encode(ChatSeal.newPictureKey())
        val sealed = ChatSeal.seal(bee, robin.public, "bee_robin", "bee", key)
        val words = ChatSeal.seal(bee, robin.public, "bee_robin", "bee", "Proud of you")
        val json = """{ "profile": {}, "conversations": [ { "id": "bee_robin", "messages": [
            { "senderId": "bee", "kind": "image", "path": "chats/bee_robin/bee/plain123.jpg" },
            { "senderId": "bee", "kind": "image", "path": "chats/bee_robin/bee/sealed12.jpg", "sealed": "${sealed.sealed}", "from": "${sealed.from}", "to": "${sealed.to}" },
            { "senderId": "bee", "kind": "text", "sealed": "${words.sealed}", "from": "${words.from}", "to": "${words.to}" },
            { "senderId": "bee", "kind": "image", "sealed": "${sealed.sealed}", "from": "${sealed.from}", "to": "${sealed.to}" },
            "not a message"
        ] }, "not a chat", { "messages": [] } ] }"""
        assertEquals(mapOf("chats/bee_robin/bee/sealed12.jpg" to key), ProfileRepository.pictureKeys(json, robin))
        assertEquals(emptyMap<String, String>(), ProfileRepository.pictureKeys(json, ChatSeal.newIdentity()))
        assertEquals(emptyMap<String, String>(), ProfileRepository.pictureKeys(json, null))
        assertEquals(emptyMap<String, String>(), ProfileRepository.pictureKeys("not json", robin))
        val opened = ProfileRepository.openedChats(kotlinx.serialization.json.Json.parseToJsonElement(json), robin).toString()
        assertTrue(key !in opened)
        assertTrue(""""text":"Proud of you"""" in opened)
    }
}

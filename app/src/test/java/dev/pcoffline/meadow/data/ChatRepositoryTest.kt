package dev.pcoffline.meadow.data

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A chat between a person and their Bumblebee, against the emulators: messages, cards, read marks and parting ways. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatRepositoryTest : EmulatorTest() {
    private val chats by lazy { ChatRepository(backend) }

    @Test
    fun `a Bumblebee gets a chat, and both read what the other sends`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)

        onBackend {
            val chat = chats.chats(bee.uid).firstWhere { it.isNotEmpty() }.single()
            assertEquals(chatId, chat.id)
            assertEquals(mapOf(robin.uid to "Robin", bee.uid to "Bee"), chat.names)
            // Blank words send nothing; the rest are trimmed.
            chats.send(chatId, "   ")
            chats.send(chatId, "  Hi Robin  ")
        }

        signInAs(robin)
        onBackend {
            val words = chats.messages(chatId).firstWhere { list -> list.any { it.text == "Hi Robin" } }
            val hi = words.single { it.text == "Hi Robin" }
            assertEquals(bee.uid, hi.senderId)
            assertEquals(MessageKind.TEXT, hi.kind)
            assertEquals(bee.uid, chats.chat(chatId).firstWhere { it?.lastSenderId == bee.uid }?.lastSenderId)

            chats.markRead(chatId)
            val read = chats.chat(chatId).firstWhere { (it?.lastReadMillis?.get(robin.uid) ?: 0) > 0 }
            assertTrue(read!!.lastReadMillis.getValue(robin.uid) >= hi.createdAtMillis)
        }
    }

    @Test
    fun `a limit card and a picture arrive as what they are`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val limit = AppLimit(APP, "Pebbles", dailyMinutes = 30, weeklyMinutes = 0)
        val picture = ChatPicture("chats/$chatId/${bee.uid}/abcdefgh12.jpg", width = 640, height = 480, gif = false)

        onBackend {
            chats.sendLimit(chatId, limit, LimitCardMode.SUGGESTED, "Suggested a limit for Pebbles")
            chats.sendPicture(chatId, picture)
            // Bee's chat also holds the backend's note that they became a Bumblebee: wait for each kind.
            val messages = chats.messages(chatId).firstWhere { list ->
                listOf(MessageKind.LIMIT, MessageKind.IMAGE).all { kind -> list.any { it.kind == kind && !it.pending } }
            }
            val card = messages.single { it.kind == MessageKind.LIMIT }
            assertEquals(LimitCardMode.SUGGESTED, card.limitMode)
            assertEquals(30, card.limit?.dailyMinutes)
            assertEquals(picture, messages.single { it.kind == MessageKind.IMAGE }.picture)
        }
    }

    @Test
    fun `a preset card arrives with its name and no app`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val preset = LimitPreset("p0", "No nights", AppLimit("", "", dailyMinutes = 60, weeklyMinutes = 0, breaks = Breaks(45, 15)))

        onBackend {
            chats.sendPreset(chatId, preset, "Shared a limit preset: No nights")
            val card = chats.messages(chatId).firstWhere { list -> list.any { it.kind == MessageKind.LIMIT && !it.pending } }
                .single { it.kind == MessageKind.LIMIT }
            assertEquals(LimitCardMode.PRESET, card.limitMode)
            assertEquals("No nights", card.presetName)
            assertEquals(preset.limit, card.limit)
        }
    }

    @Test
    fun `a card without a limit is refused`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        assertThrows(Exception::class.java) {
            onBackend { chats.sendLimit(chatId, AppLimit(APP, "Pebbles", 0, 0), LimitCardMode.SHARED, "Shared a limit for Pebbles") }
        }
    }

    @Test
    fun `when the two part ways, the chat is no longer listed and takes no messages`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        onBackend {
            chats.chats(bee.uid).firstWhere { it.isNotEmpty() }
            SocialRepository(backend).stepDown(robin.uid)
            chats.chats(bee.uid).firstWhere { it.isEmpty() }
            assertNull(chats.chat(chatId).firstWhere { it == null })
        }
        assertThrows(Exception::class.java) { onBackend { chats.send(chatId, "Still there?") } }
    }

    @Test
    fun `nobody else can read the chat`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        person("Stranger")
        assertThrows(FirebaseFirestoreException::class.java) {
            onBackend { backend.db.collection("chats").document(chatId).collection("messages").get().await() }
        }
        // A read mark the rules refuse is dropped quietly.
        onBackend { chats.markRead(chatId) }
    }

    @Test
    fun `once both have a key, words go end-to-end encrypted and only the two open them`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val robinKey = ChatSeal.newIdentity()
        val beeKey = ChatSeal.newIdentity()
        val asBee = ChatRepository(backend, MutableStateFlow(beeKey))
        val asRobin = ChatRepository(backend, MutableStateFlow(robinKey))

        onBackend {
            // Robin has no key on the chat yet: Bee's words go as now, and Bee's key goes on the chat.
            val before = asBee.chat(chatId).firstWhere { it != null }!!
            assertFalse(before.encrypted)
            asBee.send(chatId, "Plain hello", before)
            assertEquals(beeKey.publicText, asBee.chat(chatId).firstWhere { it?.keys?.get(bee.uid) != null }!!.keys[bee.uid])
        }
        signInAs(robin)
        onBackend {
            asRobin.publishKey(robin.uid, robinKey, replace = false)
            val chat = asRobin.chat(chatId).firstWhere { it?.encrypted == true }!!
            asRobin.send(chatId, "Proud of you", chat)
            val stored = backend.db.collection("chats").document(chatId).collection("messages")
                .whereEqualTo("senderId", robin.uid).get().await().documents.single { it.getString("from") != null }
            assertNull(stored.getString("text"))
            assertEquals(robinKey.publicText, stored.getString("from"))
            assertEquals(beeKey.publicText, stored.getString("to"))
            // Robin's own phone opens what Robin sent.
            val mine = asRobin.messages(chatId).firstWhere { list -> list.any { it.sealed != null } }.single { it.sealed != null }
            assertEquals("Proud of you", mine.text)
        }
        signInAs(bee)
        onBackend {
            val messages = asBee.messages(chatId).firstWhere { list -> list.any { it.sealed != null && !it.pending } }
            assertEquals("Proud of you", messages.single { it.sealed != null }.text)
            assertEquals("Plain hello", messages.single { it.text == "Plain hello" }.text)
            // A phone with another key, such as a new phone with no backup, can't open them.
            val lost = ChatRepository(backend, MutableStateFlow(ChatSeal.newIdentity())).messages(chatId)
                .firstWhere { list -> list.any { it.sealed != null } }.single { it.sealed != null }
            assertTrue(lost.unreadable)
            assertEquals("", lost.text)
        }
    }

    @Test
    fun `until this phone has its key, nothing goes in plain text to someone who has theirs`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        onBackend { chats.publishKey(bee.uid, ChatSeal.newIdentity(), replace = false) }
        signInAs(robin)
        val key = MutableStateFlow<Identity?>(null)
        val asRobin = ChatRepository(backend, key)
        onBackend {
            val chat = asRobin.chat(chatId).firstWhere { it?.keys?.get(bee.uid) != null }!!
            suspend fun sent() = backend.db.collection("chats").document(chatId).collection("messages")
                .whereEqualTo("senderId", robin.uid).get().await().documents.filter { it.getString("kind") == "text" }

            // No key comes: the message and the picture fail, and nothing is sent.
            val impatient = ChatRepository(backend, key, keyWaitMs = 100)
            assertTrue(runCatching { impatient.send(chatId, "Hello", chat) }.exceptionOrNull() is FriendlyException)
            assertTrue(runCatching { impatient.encrypts(chat) }.exceptionOrNull() is FriendlyException)
            assertTrue(sent().isEmpty())

            // The key comes a moment later: the message waits for it and goes encrypted.
            coroutineScope {
                launch {
                    delay(200)
                    key.value = ChatSeal.newIdentity()
                }
                asRobin.send(chatId, "Hello", chat)
            }
            val stored = sent().single()
            assertNull(stored.getString("text"))
            assertEquals(key.value?.publicText, stored.getString("from"))
        }
    }

    @Test
    fun `words that failed wait for their person in their chat, in order`() {
        onBackend {
            assertNull(chats.unsent("robin", "a_b").first())
            chats.keepUnsent("robin", "a_b", "First")
            chats.keepUnsent("robin", "a_b", "Second")
            assertEquals("First\nSecond", chats.unsent("robin", "a_b").first())
            assertNull(chats.unsent("robin", "a_c").first())
            assertNull(chats.unsent("sam", "a_b").first())
            chats.takeUnsent("robin", "a_b")
            assertNull(chats.unsent("robin", "a_b").first())
        }
    }

    @Test
    fun `in a chat that encrypts, a picture's key goes sealed and only the two open it`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val robinKey = ChatSeal.newIdentity()
        val beeKey = ChatSeal.newIdentity()
        val asBee = ChatRepository(backend, MutableStateFlow(beeKey))
        val asRobin = ChatRepository(backend, MutableStateFlow(robinKey))
        val pictureKey = ChatSeal.encode(ChatSeal.newPictureKey())
        val picture = ChatPicture("chats/$chatId/${robin.uid}/sealed1234.jpg", width = 640, height = 480, gif = false, key = pictureKey)

        onBackend { asBee.publishKey(bee.uid, beeKey, replace = false) }
        signInAs(robin)
        onBackend {
            // Pictures go encrypted only with a key here and one from the other person on the chat.
            assertFalse(asRobin.encrypts(null))
            assertFalse(asRobin.encrypts(asRobin.chat(chatId).firstWhere { it != null }!!.copy(keys = emptyMap())))
            asRobin.publishKey(robin.uid, robinKey, replace = false)
            val chat = asRobin.chat(chatId).firstWhere { it?.encrypted == true }!!
            assertTrue(asRobin.encrypts(chat))
            asRobin.sendPicture(chatId, picture, chat)
            val stored = backend.db.collection("chats").document(chatId).collection("messages")
                .whereEqualTo("kind", "image").get().await().documents.single()
            assertTrue(pictureKey !in stored.data.orEmpty().values.map { it.toString() })
        }
        signInAs(bee)
        onBackend {
            val opened = asBee.messages(chatId).firstWhere { list -> list.any { it.kind == MessageKind.IMAGE && !it.pending } }
                .single { it.kind == MessageKind.IMAGE }
            assertEquals(picture, opened.picture)
            assertEquals("", opened.text)
            val lost = ChatRepository(backend, MutableStateFlow(ChatSeal.newIdentity())).messages(chatId)
                .firstWhere { list -> list.any { it.kind == MessageKind.IMAGE } }.single { it.kind == MessageKind.IMAGE }
            assertTrue(lost.unreadable)
            assertNull(lost.picture?.key)
        }
    }

    @Test
    fun `a phone puts its key only where none of the person's is, unless it is the phone's first time`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val oldPhone = ChatSeal.newIdentity()
        val newPhone = ChatSeal.newIdentity()
        onBackend {
            chats.publishKey(bee.uid, oldPhone, replace = false)
            assertEquals(oldPhone.publicText, chats.chat(chatId).firstWhere { it?.keys?.get(bee.uid) != null }!!.keys[bee.uid])
            chats.publishKey(bee.uid, newPhone, replace = false)
            assertEquals(oldPhone.publicText, chats.chat(chatId).firstWhere { true }!!.keys[bee.uid])
            chats.publishKey(bee.uid, newPhone, replace = true)
            assertEquals(newPhone.publicText, chats.chat(chatId).firstWhere { it?.keys?.get(bee.uid) == newPhone.publicText }!!.keys[bee.uid])
        }
    }

    private companion object {
        const val APP = "com.example.pebbles"
    }
}

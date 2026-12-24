package dev.pcoffline.meadow.pictures.stories

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableStateOf
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.ChatPicture
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.SealedText
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import org.junit.Test
import java.io.File

/** A chat becomes end-to-end encrypted once both people have the update (#256). */
class EncryptedChatStory : Story("Chats are end-to-end encrypted") {
    private val key = "A".repeat(43) + "="
    private val robin = DemoGarden.robin
    private val maya = DemoGarden.maya

    private fun plain(id: String, from: String, text: String, minute: Int) =
        ChatMessage(id, from, text, MessageKind.TEXT, null, minute * 60_000L, pending = false)

    private fun sealed(id: String, from: String, text: String, minute: Int, unreadable: Boolean = false) =
        plain(id, from, if (unreadable) "" else text, minute).copy(sealed = SealedText("c2VhbGVk", key, key), unreadable = unreadable)

    private fun photo(id: String, from: String, minute: Int, encrypted: Boolean) =
        plain(id, from, "", minute).copy(
            kind = MessageKind.IMAGE,
            picture = ChatPicture("chats/c/$from/$id.jpg", 800, 600, gif = false, key = if (encrypted) key else null),
            sealed = if (encrypted) SealedText("c2VhbGVk", key, key) else null,
        )

    /** A plain green photo, drawn here so that the story needs no file. */
    private fun photoFile(): File = File(compose.activity.cacheDir, "story-photo.jpg").apply {
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(156, 196, 120)) }
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    @Test
    fun story() {
        val before = listOf(
            plain("m1", maya.uid, "How was the weekend without TikTok?", 1),
            plain("m2", robin.uid, "Great! I read a whole book 📚", 2),
            photo("m2a", robin.uid, 2, encrypted = false),
        )
        val chat = mutableStateOf(DemoGarden.chat.copy(lastReadMillis = mapOf(robin.uid to Long.MAX_VALUE)))
        val messages = mutableStateOf(before)
        show(firstCaption = "Robin has the update. Maya doesn't yet, so the chat looks as before.") {
            ChatContent(robin, chat.value, messages.value, pictureFile = { photoFile() })
        }
        step("Maya updates. A line shows where encryption starts, and older messages say Not encrypted.") {
            chat.value = chat.value.copy(keys = mapOf(robin.uid to key, maya.uid to key))
        }
        step("New messages go below the line, end-to-end encrypted.") {
            messages.value = before + sealed("m3", maya.uid, "Proud of you 🌸", 3) + sealed("m4", robin.uid, "Thanks! Reading hour tonight? 📖", 4)
        }
        step("Photos go end-to-end encrypted too. A photo sent before says Not encrypted.") {
            messages.value = messages.value + photo("m5", maya.uid, 5, encrypted = true)
        }
        step("On a new phone with no backup, encrypted messages can't be opened. New ones work.") {
            messages.value = before + sealed("m3", maya.uid, "", 3, unreadable = true) + sealed("m4", robin.uid, "", 4, unreadable = true) +
                photo("m5", maya.uid, 5, encrypted = true).copy(unreadable = true) + sealed("m6", maya.uid, "Welcome to your new phone 🌼", 6)
        }
    }
}

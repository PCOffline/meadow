package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.SealedText
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatContent
import dev.pcoffline.meadow.ui.relativeTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The words of a chat: who a screen reader says wrote them, how long they can be, and what comes back. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ChatTextTest : ScreenTest() {
    private val robin = DemoGarden.robin
    private val maya = DemoGarden.maya

    private fun message(id: String, text: String, from: String) =
        ChatMessage(id, from, text, MessageKind.TEXT, null, 1_000L, pending = false)

    private fun typed(): String =
        compose.onNode(hasSetTextAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    @Test
    fun `a screen reader says who wrote each message`() {
        val locked = message("m3", "", maya.uid).copy(sealed = SealedText("c2VhbGVk", "a", "b"), unreadable = true)
        show { ChatContent(robin, DemoGarden.chat, listOf(message("m1", "Hello", maya.uid), message("m2", "Good morning", robin.uid), locked)) }
        compose.onNodeWithContentDescription("${maya.displayName}: Hello").assertExists()
        compose.onNodeWithContentDescription("You: Good morning").assertExists()
        compose.onNodeWithContentDescription("${maya.displayName}: ${text(R.string.chat_cant_open)}").assertExists()
        assertAccessible()
    }

    @Test
    fun `a paste that is too long keeps its start`() {
        show { ChatContent(robin, DemoGarden.chat, emptyList()) }
        compose.onNode(hasSetTextAction()).performTextInput("a".repeat(2_500))
        assertEquals("a".repeat(2_000), typed())
        // The box is full, and stays as it is.
        compose.onNode(hasSetTextAction()).performTextInput("b")
        assertEquals("a".repeat(2_000), typed())
    }

    @Test
    fun `a paste that is too long never ends in half an emoji`() {
        show { ChatContent(robin, DemoGarden.chat, emptyList()) }
        compose.onNode(hasSetTextAction()).performTextInput("a".repeat(1_999) + "🌼🌼")
        assertEquals("a".repeat(1_999), typed())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `a paste in the middle leaves the words around it whole`() {
        show { ChatContent(robin, DemoGarden.chat, emptyList()) }
        val box = compose.onNode(hasSetTextAction())
        box.performTextInput("Start End")
        box.performTextInputSelection(TextRange(6))
        box.performTextInput("x".repeat(3_000))
        assertEquals("Start " + "x".repeat(1_991) + "End", typed())
    }

    @Test
    fun `words that failed after I left are back in the box, before what I typed`() {
        var unsent by mutableStateOf<String?>(null)
        show { ChatContent(robin, DemoGarden.chat, emptyList(), unsent = unsent, onUnsentBack = { unsent = null }) }
        compose.onNode(hasSetTextAction()).performTextInput("Second")
        compose.runOnIdle { unsent = "First" }
        compose.waitForIdle()
        assertEquals("First\nSecond", typed())
        assertEquals(null, unsent)
    }

    @Test
    fun `a time moves on while it is on screen`() {
        val sent = 1_000_000L
        var now = sent + 5_000L
        show { Text(relativeTime(sent) { now }) }
        node(R.string.time_just_now).assertExists()
        now = sent + 5 * 60_000L
        compose.mainClock.advanceTimeBy(61_000L)
        compose.waitForIdle()
        node(R.string.time_just_now).assertDoesNotExist()
        compose.onNode(hasText(relativeTime(app, sent, now))).assertExists()
    }
}

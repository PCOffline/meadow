package dev.pcoffline.meadow.ui.screens

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.notifications.Notifier
import dev.pcoffline.meadow.ui.chat.ChatOnScreen
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * While a chat is on the screen and Meadow is in front, its messages don't notify (#211). When the
 * screen pauses (Meadow in the background, the screen off) or leaves, they notify again.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatOnScreenTest : ScreenTest() {
    private val manager = app.getSystemService(NotificationManager::class.java)
    private lateinit var notifier: Notifier

    @Before
    fun setUpNotifier() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        notifier = Notifier(app, AppGraph.store).apply { createChannels() }
    }

    private class Screen : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun push(chatId: String) = notifier.fromPush(
        mapOf("to" to "sam", "type" to "chat", "chatId" to chatId, "title" to "Bee", "body" to "Hi"),
        signedInUid = "sam",
    )

    private fun shown(chatId: String) = shadowOf(manager).getNotification(chatId.hashCode()) != null

    @Test
    fun `the chat on the screen doesn't notify, and does again after a pause`() {
        val screen = Screen().apply { registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) { ChatOnScreen("chat-1", notifier) }
        }
        compose.waitForIdle()

        push("chat-1")
        push("chat-2")
        assertEquals(false, shown("chat-1"))
        assertEquals(true, shown("chat-2"))

        // Meadow goes to the background, or the screen goes off.
        compose.runOnIdle { screen.registry.currentState = Lifecycle.State.STARTED }
        push("chat-1")
        assertEquals(true, shown("chat-1"))

        // Back in front: the chat's notification goes, and the other chat's stays.
        compose.runOnIdle { screen.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        assertEquals(false, shown("chat-1"))
        assertEquals(true, shown("chat-2"))
    }

    @Test
    fun `after the chat screen leaves, its messages notify again`() {
        val screen = Screen().apply { registry.currentState = Lifecycle.State.RESUMED }
        var open by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) { if (open) ChatOnScreen("chat-1", notifier) }
        }
        compose.waitForIdle()
        push("chat-1")
        assertEquals(false, shown("chat-1"))

        open = false
        compose.waitForIdle()
        push("chat-1")
        assertEquals(true, shown("chat-1"))
    }
}

package dev.pcoffline.meadow.ui

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.snapshots
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.ChatRepository
import dev.pcoffline.meadow.data.ChatSeal
import dev.pcoffline.meadow.data.EmulatorTest
import dev.pcoffline.meadow.data.LimitCardMode
import dev.pcoffline.meadow.data.LimitsRepository
import dev.pcoffline.meadow.data.RequestRepository
import dev.pcoffline.meadow.data.RequestType
import dev.pcoffline.meadow.data.SocialRepository
import dev.pcoffline.meadow.data.UserProfile
import dev.pcoffline.meadow.data.stringList
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.chat.ChatScreen
import dev.pcoffline.meadow.ui.chat.ChatViewModel
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** A chat on screen against the emulators: what is sent arrives, and a Bumblebee can be removed and kept. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ChatScreenTest : EmulatorTest() {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun startTheApp() {
        AppGraph.init(app)
        AppGraph.store.clearAll()
        AppGraph.backendReady = true
    }

    private fun text(id: Int, vararg args: Any) = app.getString(id, *args)

    /** Waits for [condition], turning the main thread, where the app's actions end. */
    private fun waitOnMain(seen: () -> Any? = { null }, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + WAIT_MS
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "Waited ${WAIT_MS / 1000} s; saw ${seen()}" }
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            Thread.sleep(20)
        }
    }

    private fun waitForText(value: String) =
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasText(value, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `words sent in a chat arrive, and a Bumblebee can be removed, then kept`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        signInAs(robin)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        var profile by mutableStateOf(DemoGarden.robin.copy(uid = robin.uid, displayName = "Robin", approverIds = listOf(bee.uid)))
        val snackbar = SnackbarHostState()
        compose.setContent {
            MeadowTheme { CompositionLocalProvider(LocalSnackbar provides snackbar) { ChatScreen(profile, chatId, onBack = {}) } }
        }

        // The chat loads with the other person's name.
        waitForText("Bee")
        compose.onNode(hasSetTextAction()).performTextInput("Hello Bee")
        compose.onNodeWithContentDescription(text(R.string.action_send)).performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasText("Hello Bee")).fetchSemanticsNodes().size == 1 }

        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        compose.onNodeWithText(text(R.string.chat_remove_bee)).performClick()
        compose.onNode(hasText(text(R.string.circle_remove_title, "Bee")) and hasAnyAncestor(isDialog())).assertExists()
        compose.onNode(hasText(text(R.string.action_remove)) and hasAnyAncestor(isDialog())).performClick()
        // The backend starts the day's wait before the Bumblebee leaves.
        onBackend {
            backend.account(robin.uid).snapshots().firstWhere { it.get("pendingRemovals.${bee.uid}") != null }
        }
        // The function writes the wait before it answers, and the menu takes no tap until it has
        // answered. Its message says that it has.
        val removing = text(R.string.circle_bee_removing, "Bee")
        waitOnMain(seen = { snackbar.currentSnackbarData?.visuals?.message }) { snackbar.currentSnackbarData?.visuals?.message == removing }

        compose.runOnIdle { profile = profile.copy(pendingRemovals = mapOf(bee.uid to System.currentTimeMillis())) }
        compose.onNodeWithContentDescription(text(R.string.action_more)).performClick()
        compose.onNodeWithText(text(R.string.chat_keep_bee)).performClick()
        onBackend {
            backend.account(robin.uid).snapshots().firstWhere { it.get("pendingRemovals.${bee.uid}") == null }
        }
        onBackend { assert(bee.uid in backend.account(robin.uid).snapshots().firstWhere { true }.stringList("approverIds")) }
    }

    /** Robin asks Bee, Robin's Bumblebee, for 20 more minutes on Pebbles. Bee stays signed in. */
    private fun askedInChat(): Triple<Person, Person, String> {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        signInAs(robin)
        onBackend {
            val requests = RequestRepository(backend)
            LimitsRepository(backend, store, requests).save(AppLimit("com.example.pebbles", "Pebbles", 30, 0))
            requests.create(RequestType.EXTRA_TIME, message = "One more level", packageName = "com.example.pebbles", appName = "Pebbles", minutes = 20)
        }
        return Triple(robin, bee, ChatRepository.chatIdFor(robin.uid, bee.uid))
    }

    private fun showChat(me: UserProfile, chatId: String) = compose.setContent {
        MeadowTheme { CompositionLocalProvider(LocalSnackbar provides remember { SnackbarHostState() }) { ChatScreen(me, chatId, onBack = {}) } }
    }

    private val summary get() = app.resources.getQuantityString(R.plurals.request_extra_time, 20, 20, "Pebbles")

    @Test
    fun `a request asked for shows in the chat as its card, for the asker`() {
        val (robin, bee, chatId) = askedInChat()
        showChat(DemoGarden.robin.copy(uid = robin.uid, displayName = "Robin", approverIds = listOf(bee.uid)), chatId)
        waitForText(summary)
        compose.onNodeWithText(text(R.string.request_withdraw)).assertExists()
    }

    @Test
    fun `and for the Bumblebee asked, who can answer it`() {
        val (robin, bee, chatId) = askedInChat()
        signInAs(bee)
        showChat(DemoGarden.robin.copy(uid = bee.uid, displayName = "Bee", approveeIds = listOf(robin.uid)), chatId)
        waitForText(summary)
        compose.onNodeWithText(text(R.string.request_say_yes)).assertExists()
        // A garden I look after is a tap away.
        compose.onNodeWithContentDescription(text(R.string.chat_see_garden, "Robin")).assertExists()
    }

    @Test
    fun `from the chat, a Bumblebee can be asked to be mine too, and then it waits`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        // Bee looks after Robin's garden, and asks Robin to look after Bee's.
        showChat(DemoGarden.robin.copy(uid = bee.uid, displayName = "Bee", approverIds = emptyList(), approveeIds = listOf(robin.uid)), chatId)
        waitForText(text(R.string.chat_ask_bee, "Robin"))
        compose.onNodeWithText(text(R.string.chat_ask_bee, "Robin")).performClick()
        compose.onNodeWithText(text(R.string.chat_ask_title, "Robin")).assertExists()
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.onNodeWithText(text(R.string.chat_ask_bee, "Robin")).performClick()
        compose.onNodeWithText(text(R.string.chat_ask_confirm)).performClick()

        onBackend { SocialRepository(backend).outgoingInvites(bee.uid).firstWhere { list -> list.any { it.toUid == robin.uid && !it.offer } } }
        waitForText(text(R.string.chat_ask_waiting, "Robin"))
    }

    @Test
    fun `from the chat, I can offer to look after their garden`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        signInAs(robin)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        // Robin is looked after by Bee, and offers to look after Bee's garden in return.
        showChat(DemoGarden.robin.copy(uid = robin.uid, displayName = "Robin", approverIds = listOf(bee.uid), approveeIds = emptyList()), chatId)
        waitForText(text(R.string.chat_offer_bee, "Bee"))
        compose.onNodeWithText(text(R.string.chat_offer_bee, "Bee")).performClick()
        compose.onNodeWithText(text(R.string.chat_offer_title, "Bee")).assertExists()
        compose.onNodeWithText(text(R.string.chat_offer_confirm)).performClick()

        onBackend { SocialRepository(backend).outgoingInvites(robin.uid).firstWhere { list -> list.any { it.toUid == bee.uid && it.offer } } }
    }

    @Test
    fun `a suggestion from my Bumblebee is applied from its card, and Change opens it to edit`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val site = AppLimit("site:example.com", "example.com", 20, 0)
        onBackend { ChatRepository(backend).sendLimit(chatId, site, LimitCardMode.SUGGESTED, "Suggested a limit for example.com") }
        signInAs(robin)
        val copied = mutableListOf<AppLimit>()
        compose.setContent {
            MeadowTheme {
                CompositionLocalProvider(LocalSnackbar provides remember { SnackbarHostState() }) {
                    ChatScreen(
                        DemoGarden.robin.copy(uid = robin.uid, displayName = "Robin", approverIds = listOf(bee.uid)), chatId,
                        onBack = {}, onCopyLimit = { copied += it },
                    )
                }
            }
        }
        waitForText(text(R.string.limit_card_suggested))
        compose.onNodeWithText(text(R.string.limit_change)).performClick()
        assertEquals(listOf(site), copied)

        compose.onNodeWithText(text(R.string.limit_apply)).performClick()
        val saved = onBackend { backend.user(robin.uid).collection("limits").document(site.packageName).snapshots().firstWhere { it.exists() } }
        assertEquals(20L, saved.getLong("dailyMinutes"))
    }

    @Test
    fun `after Apply, the message names the app as this phone does`() {
        val pkg = "com.example.kiesel"
        val pm = shadowOf(app.packageManager)
        val info = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = "Kiesel" }
        pm.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = info })
        val main = ComponentName(pkg, "$pkg.Main")
        pm.addOrUpdateActivity(ActivityInfo().apply { packageName = pkg; name = main.className; applicationInfo = info })
        pm.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        AppGraph.catalog.invalidate()

        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        onBackend { ChatRepository(backend).sendLimit(chatId, AppLimit(pkg, "Pebbles", 20, 0), LimitCardMode.SUGGESTED, "Suggested a limit for Pebbles") }
        signInAs(robin)
        val snackbar = SnackbarHostState()
        compose.setContent {
            MeadowTheme {
                CompositionLocalProvider(LocalSnackbar provides snackbar) {
                    ChatScreen(DemoGarden.robin.copy(uid = robin.uid, displayName = "Robin", approverIds = listOf(bee.uid)), chatId, onBack = {})
                }
            }
        }
        waitForText(text(R.string.limit_apply))
        compose.onNodeWithText(text(R.string.limit_apply)).performClick()
        waitOnMain({ snackbar.currentSnackbarData?.visuals?.message }) {
            snackbar.currentSnackbarData?.visuals?.message == text(R.string.limit_apply_done, "Kiesel")
        }
    }

    @Test
    fun `a message that fails after I leave the chat says so, and is back in the box when I return`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        // Bee's phone has a key and this phone never gets one, so the message can't be sent.
        onBackend { ChatRepository(backend).publishKey(bee.uid, ChatSeal.newIdentity(), replace = false) }
        signInAs(robin)
        val viewModel = ChatViewModel(chatId, robin.uid, ChatRepository(backend, MutableStateFlow(null)))
        val snackbar = SnackbarHostState()
        var open by mutableStateOf(true)
        compose.setContent {
            MeadowTheme {
                CompositionLocalProvider(LocalSnackbar provides snackbar) {
                    if (open) {
                        ChatScreen(
                            DemoGarden.robin.copy(uid = robin.uid, displayName = "Robin", approverIds = listOf(bee.uid)), chatId,
                            onBack = {}, viewModel = viewModel,
                        )
                    }
                }
            }
        }
        waitForText("Bee")
        compose.onNode(hasSetTextAction()).performTextInput("See you tomorrow")
        compose.onNodeWithContentDescription(text(R.string.action_send)).performClick()
        open = false
        compose.waitForIdle()
        // Past the time that a message waits for the key.
        shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.SECONDS)
        waitOnMain({ snackbar.currentSnackbarData?.visuals?.message }) {
            snackbar.currentSnackbarData?.visuals?.message == text(R.string.chat_not_sent, "Bee")
        }

        open = true
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasSetTextAction() and hasText("See you tomorrow")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a limit shared with me can be copied from its card`() {
        val robin = person("Robin")
        val bee = person("Bee")
        makeBumblebee(robin, bee)
        signInAs(robin)
        val chatId = ChatRepository.chatIdFor(robin.uid, bee.uid)
        val shared = AppLimit("com.example.pebbles", "Pebbles", 30, 0)
        onBackend { ChatRepository(backend).sendLimit(chatId, shared, LimitCardMode.SHARED, "Shared a limit for Pebbles") }
        signInAs(bee)
        val copied = mutableListOf<AppLimit>()
        compose.setContent {
            MeadowTheme {
                CompositionLocalProvider(LocalSnackbar provides remember { SnackbarHostState() }) {
                    ChatScreen(
                        DemoGarden.robin.copy(uid = bee.uid, displayName = "Bee", approveeIds = listOf(robin.uid)), chatId,
                        onBack = {}, onCopyLimit = { copied += it },
                    )
                }
            }
        }
        waitForText(text(R.string.limit_card_shared))
        compose.onNodeWithText(text(R.string.limit_menu_copy)).performClick()
        assertEquals(listOf(shared), copied)
    }
}

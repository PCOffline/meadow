package dev.pcoffline.meadow

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.hasExtra
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.EmulatorFriend.Companion.await
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.containsString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End to end, the circle from Kai's phone, with Sam played by the test. Invites by friend code
 * both ways: declined, accepted, cancelled; a Bumblebee removed and kept after all; and invite
 * links: shared, mistyped and Kai's own. Each step is checked on screen and in the backend.
 */
@RunWith(AndroidJUnit4::class)
class CircleJourneyTest : EndToEndTest() {
    private val people = mutableListOf<EmulatorFriend>()

    @Before
    fun catchSharing() {
        Intents.init()
        // The share sheet is Android's, outside the app: it's checked as asked for, not opened.
        intending(hasAction(Intent.ACTION_CHOOSER)).respondWith(ActivityResult(Activity.RESULT_OK, null))
    }

    @After
    fun closePeople() {
        Intents.release()
        people.forEach { it.close() }
    }

    private fun friendCodeOf(person: EmulatorFriend) = backendDoc("users/${person.uid}/private/account")!!.string("friendCode")!!

    /** Waits for [matcher] somewhere in People, scrolling to it: the list is longer than the screen. */
    private fun seeInCircle(matcher: SemanticsMatcher) =
        eventually("$matcher in the circle") { runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(matcher) }.isSuccess }

    private fun tapInCircle(matcher: SemanticsMatcher) {
        seeInCircle(matcher)
        compose.onNode(matcher).performClick()
    }

    /** Whether an invite from [from] to [to] is still waiting, read from the backend. */
    private fun pendingInvite(from: EmulatorFriend, to: EmulatorFriend) = backendDocs("invites").any {
        it.string("fromUid") == from.uid && it.string("toUid") == to.uid && it.string("status") == "pending"
    }

    private fun kaiAndSam(): Pair<EmulatorFriend, EmulatorFriend> {
        val kai = EmulatorFriend.create(app, "Kai", "🌷").also(people::add)
        val sam = EmulatorFriend.create(app, "Sam", "🌻").also(people::add)
        signInAs(kai)
        return kai to sam
    }

    @Test
    fun anInviteByCodeCanBeTurnedDownThenAccepted() {
        val (kai, sam) = kaiAndSam()
        ActivityScenario.launch(MainActivity::class.java).use {
            intoTheGarden("Kai")
            tab(R.string.tab_people).performClick()
            waitFor(R.string.people_title)

            // Sam asks by Kai's code; Kai says not now, and nothing changes.
            sam.call("sendInvite", mapOf("friendCode" to friendCodeOf(kai)))
            seeInCircle(hasText(text(R.string.circle_invite_title, "Sam")))
            tapInCircle(hasText(text(R.string.circle_invite_decline)))
            eventually("the invite answered") { !pendingInvite(sam, kai) }
            assertEquals(emptyList<String>(), backendDoc("users/${sam.uid}/private/account")!!.strings("approverIds"))

            // Asked again, Kai says yes: the welcome shows though the invite is gone, and Sam's
            // garden is one Kai looks after.
            sam.call("sendInvite", mapOf("friendCode" to friendCodeOf(kai)))
            tapInCircle(hasText(text(R.string.circle_invite_accept)))
            waitForText(text(R.string.circle_invite_accepted, "Sam"))
            waitForBackend("users/${sam.uid}/private/account") { it.strings("approverIds") == listOf(kai.uid) }
            // The message sits over the bottom of the list, where Sam's garden is.
            waitForSnackbarToGo(R.string.circle_invite_accepted, "Sam")
            // Sam opens their chat, and from there their page, with nothing planted yet to show.
            tapInCircle(hasText("Sam") and hasClickAction())
            described(text(R.string.chat_see_garden, "Sam")).performClick()
            waitForText(text(R.string.friend_step_down, "Sam"))
        }
    }

    @Test
    fun aBumblebeeInvitedByCodeCanBeCancelledRemovedAndKept() {
        val (kai, sam) = kaiAndSam()
        ActivityScenario.launch(MainActivity::class.java).use {
            intoTheGarden("Kai")
            tab(R.string.tab_people).performClick()
            waitFor(R.string.people_title)
            val code = hasSetTextAction() and hasText(text(R.string.invite_code_placeholder))
            // The plus button moves when the welcome card comes or goes: it's tapped at rest.
            val invite = { tapAtRest(hasContentDescription(text(R.string.people_invite_more)), "People's plus button") }

            // Kai invites Sam by code, then thinks better of it.
            invite()
            typeIntoSheet(code, friendCodeOf(sam))
            node(R.string.invite_code_button).performClick()
            waitFor(R.string.invite_code_sent)
            assertTrue(pendingInvite(kai, sam))
            tapInCircle(hasText(text(R.string.action_cancel)))
            eventually("the invite cancelled") { !pendingInvite(kai, sam) }
            // With nobody again, the welcome card comes back over the plus button.
            waitFor(R.string.people_welcome_body)

            // Invited again, Sam says yes.
            invite()
            typeIntoSheet(code, friendCodeOf(sam))
            node(R.string.invite_code_button).performClick()
            var inviteId = ""
            eventually("the invite reaching Sam") {
                inviteId = await(sam.db.collection("invites").whereEqualTo("toUid", sam.uid).whereEqualTo("status", "pending").limit(1).get())
                    .documents.firstOrNull()?.id.orEmpty()
                inviteId.isNotEmpty()
            }
            sam.call("respondInvite", mapOf("inviteId" to inviteId, "accept" to true))
            waitForBackend("users/${kai.uid}/private/account") { it.strings("approverIds") == listOf(sam.uid) }

            // Removing Sam, from their chat, takes a day, so it can't dodge a "not today"; until
            // then, Kai can keep Sam, from People or the chat.
            tapInCircle(hasText("Sam") and hasClickAction())
            waitForText(text(R.string.chat_placeholder))
            described(text(R.string.action_more)).performClick()
            node(R.string.chat_remove_bee).performClick()
            inDialog(text(R.string.circle_remove_title, "Sam")).assertExists()
            inDialog(text(R.string.action_remove)).performClick()
            waitForText(text(R.string.circle_bee_removing, "Sam"))
            waitForBackend("users/${kai.uid}/private/account") { it.optJSONObject("pendingRemovals")?.toString()?.contains(sam.uid) == true }
            waitForSnackbarToGo(R.string.circle_bee_removing, "Sam")
            compose.onNodeWithContentDescription(text(R.string.action_back)).performClick()
            tapInCircle(hasText(text(R.string.circle_bee_keep)))
            waitForText(text(R.string.circle_bee_kept, "Sam"))
            waitForBackend("users/${kai.uid}/private/account") { it.optJSONObject("pendingRemovals")?.toString()?.contains(sam.uid) != true }
            assertEquals(listOf(sam.uid), backendDoc("users/${kai.uid}/private/account")!!.strings("approverIds"))
        }
    }

    @Test
    fun inviteLinksAreSharedAndOnlyFriendsCanUseThem() {
        val (kai, _) = kaiAndSam()
        ActivityScenario.launch(MainActivity::class.java).use {
            intoTheGarden("Kai")
            tab(R.string.tab_people).performClick()
            waitFor(R.string.people_title)

            // Sharing a link makes one and hands it to the share sheet.
            tapAtRest(hasContentDescription(text(R.string.people_invite_more)), "People's plus button")
            node(R.string.invite_link_button).performClick()
            waitForBackendDocs("inviteLinks") { links -> links.any { it.string("ownerUid") == kai.uid } }
            val shared = allOf(hasAction(Intent.ACTION_CHOOSER), hasExtra(Intent.EXTRA_INTENT, hasExtra(Intent.EXTRA_TEXT, containsString("/i/"))))
            try {
                poll("the link handed to the share sheet") { Intents.getIntents().any { shared.matches(it) } }
            } catch (e: AssertionError) {
                throw AssertionError("${e.message} Started: ${Intents.getIntents().map { "${it.action} ${it.extras?.keySet()}" }}", e)
            }

            // Kai's own link, pasted into the friend code field, can't make Kai their own Bumblebee.
            val token = kai.call("createInviteLink")!!["token"] as String
            val field = hasSetTextAction() and hasText(text(R.string.invite_code_placeholder))
            typeIntoSheet(field, "https://${BuildConfig.LINK_HOST}/i/$token")
            node(R.string.invite_code_button).performClick()
            waitFor(R.string.accept_invite_own)
            inDialog(text(R.string.action_ok)).performClick()
            assertTrue(backendDoc("users/${kai.uid}/private/account")!!.strings("approverIds").isEmpty())

            // The friend code, behind the gardens' plus button, can be copied to send another way.
            compose.onNodeWithContentDescription(text(R.string.circle_join_title)).performClick()
            compose.onNodeWithContentDescription(text(R.string.join_code_copy)).performClick()
            waitFor(R.string.join_code_copied)
        }
    }
}

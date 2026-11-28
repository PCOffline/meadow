package dev.pcoffline.meadow

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.EmulatorFriend.Companion.await
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.enforcement.GuardianAccessibilityService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End to end, Breaks (#215). Alone, Kai turns them on in the editor, and after a minute of
 * Pebbles in a row, the garden keeper rests it for a break: the rest screen and the garden say
 * when it opens again. With a Bumblebee, an earlier break saves at once, a shorter one asks Sam
 * and arrives once Sam says yes, and turning Breaks off asks too.
 */
@RunWith(AndroidJUnit4::class)
class BreaksJourneyTest : EndToEndTest() {
    private val people = mutableListOf<EmulatorFriend>()
    private val keeper get() = "${app.packageName}/${GuardianAccessibilityService::class.java.name}"

    @After
    fun undo() {
        people.forEach { it.close() }
        // Phone-wide settings outlast the app's data, so they're undone for the tests after.
        shell("settings delete secure enabled_accessibility_services")
        shell("settings put secure accessibility_enabled 0")
        shell("appops set ${app.packageName} GET_USAGE_STATS default")
    }

    private fun openTheLimit() {
        waitForText("Pebbles")
        compose.onNode(hasText("Pebbles") and hasClickAction()).performScrollTo().performClick()
        waitFor(R.string.limit_editor_existing)
    }

    private fun breaksSwitch() = compose.onNode(isToggleable() and hasText(text(R.string.breaks_title)))

    /** Opens the keypad for the Breaks field [label] that reads [now], types [keys] and OK. */
    private fun amount(label: Int, now: String, vararg keys: String) {
        compose.onNodeWithContentDescription("${text(label)} $now").performScrollTo().performClick()
        keys.forEach { inDialog(it).performClick() }
        inDialog(text(R.string.action_ok)).performClick()
    }

    private fun samsInbox(sam: EmulatorFriend): List<String> =
        await(sam.db.collection("users/${sam.uid}/inbox").get()).documents.map { it.id }

    @Test
    fun aBreakFollowsAMinuteInARow() {
        ActivityScenario.launch(MainActivity::class.java).use {
            startAsGuest("Kai")
            val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser!!.uid
            val limit = "users/$uid/limits/$pebbles"
            runBlocking { AppGraph.limits.save(AppLimit(pebbles, "Pebbles", 60, 0)) }

            // On gives a break after 30m, for 1h. Here: after 1m, for 6m, the shortest a break can be.
            openTheLimit()
            breaksSwitch().performScrollTo().performClick()
            amount(R.string.breaks_after, "30m", "1")
            compose.onNodeWithContentDescription("${text(R.string.breaks_rest)} 1h").performScrollTo().performClick()
            inDialog("5").performClick()
            // Five minutes away doesn't end a use, so it isn't a break.
            inDialog(text(R.string.breaks_rest_min)).assertExists()
            compose.onNodeWithContentDescription(text(R.string.keypad_delete)).performClick()
            inDialog("6").performClick()
            inDialog(text(R.string.action_ok)).performClick()
            tapWhenEnabled(R.string.action_save)
            waitForBackend(limit) { it.int("breakAfterMinutes") == 1 && it.int("breakMinutes") == 6 }
            eventually("the breaks on this phone") { AppGraph.store.limits.value.single { it.packageName == pebbles }.breaks == Breaks(1, 6) }

            // A minute of Pebbles in a row, and the keeper rests it.
            shell("appops set ${app.packageName} GET_USAGE_STATS allow")
            shell("settings put secure enabled_accessibility_services $keeper")
            shell("settings put secure accessibility_enabled 1")
            eventually("the garden keeper running") { GuardianAccessibilityService.running }
            openPebbles()
            waitForText(text(R.string.rest_title_break), timeout = 150_000)
            waitForText(text(R.string.rest_body_break, "Pebbles", "1m", "|").substringBefore("|"), substring = true)
            val budget = AppGraph.engine.budget(pebbles, forceRefresh = true)!!
            assertTrue("resting for a break: $budget", budget.restingByBreak)
            assertTrue("about 6 minutes to go: ${budget.wakesInMs}", budget.wakesInMs!! in 4 * 60_000L..6 * 60_000L)

            // The garden says when it opens again.
            node(R.string.rest_home).performScrollTo().performClick()
            shell("am start -W -n ${app.packageName}/${MainActivity::class.java.name}")
            waitForText(text(R.string.garden_tile_on_break, "|").substringBefore("|"), substring = true)
        }
    }

    @Test
    fun withABumblebeeOnlyLooserBreaksAsk() {
        val kai = EmulatorFriend.create(app, "Kai", "🌷").also(people::add)
        val sam = EmulatorFriend.create(app, "Sam", "🌻").also(people::add)
        val token = kai.call("createInviteLink")!!["token"] as String
        sam.call("acceptInviteLink", mapOf("token" to token))
        signInAs(kai)
        val limit = "users/${kai.uid}/limits/$pebbles"

        ActivityScenario.launch(MainActivity::class.java).use {
            intoTheGarden("Kai")
            runBlocking { AppGraph.limits.save(AppLimit(pebbles, "Pebbles", 60, 0, breaks = Breaks(30, 60))) }
            eventually("Sam counted as Kai's Bumblebee") { AppGraph.store.approverCount.value == 1 }
            waitForBackend(limit) { it.int("breakAfterMinutes") == 30 }

            // An earlier break is stricter: saved at once, without asking.
            openTheLimit()
            amount(R.string.breaks_after, "30m", "2", "0")
            tapWhenEnabled(R.string.action_save)
            waitForBackend(limit) { it.int("breakAfterMinutes") == 20 && it.int("breakMinutes") == 60 }
            assertEquals(emptyList<String>(), samsInbox(sam))
            // The note that it's saved sits at the bottom, over the Breaks card: wait until it goes.
            waitForSnackbarToGo(R.string.limit_editor_updated)

            // A shorter break asks Sam. The request names the breaks as they are and as asked.
            openTheLimit()
            amount(R.string.breaks_rest, "1h", "3", "0")
            waitFor(R.string.limit_editor_loosens_title)
            typeInto(hasSetTextAction() and hasText(text(R.string.limit_editor_note)), "Half an hour is enough")
            tapWhenEnabled(R.string.limit_editor_ask)
            waitFor(R.string.limit_editor_requested)
            var id = ""
            eventually("a request in Sam's inbox") { samsInbox(sam).firstOrNull()?.also { id = it } != null }
            val asked = backendDoc("requests/$id")!!
            assertEquals(20, asked.int("breakAfterMinutes"))
            assertEquals(30, asked.int("breakMinutes"))
            assertEquals(60, backendDoc(limit)!!.int("breakMinutes"))
            sam.call("decideRequest", mapOf("requestId" to id, "approve" to true))
            waitForBackend(limit) { it.int("breakMinutes") == 30 }
            eventually("the shorter break on this phone") { AppGraph.store.limits.value.single { it.packageName == pebbles }.breaks == Breaks(20, 30) }
            waitForSnackbarToGo(R.string.limit_editor_requested)

            // Off is looser too: it asks, and the breaks stay until Sam answers.
            openTheLimit()
            breaksSwitch().performScrollTo().performClick()
            waitFor(R.string.limit_editor_loosens_title)
            tapWhenEnabled(R.string.limit_editor_ask)
            waitFor(R.string.limit_editor_requested)
            eventually("a second request") { samsInbox(sam).size == 2 }
            val second = samsInbox(sam).first { it != id }
            assertNull(backendDoc("requests/$second")!!.int("breakAfterMinutes"))
            assertEquals(30, backendDoc(limit)!!.int("breakMinutes"))
        }
    }
}

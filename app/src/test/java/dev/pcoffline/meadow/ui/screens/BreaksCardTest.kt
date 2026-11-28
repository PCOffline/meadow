package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Breaks
import dev.pcoffline.meadow.data.ChangeOutcome
import dev.pcoffline.meadow.ui.components.MeadowCard
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.BreaksCard
import dev.pcoffline.meadow.ui.limits.LimitEditor
import dev.pcoffline.meadow.ui.limits.LimitEditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Breaks card (#215): on and off, its two amounts on the keypad, and what the editor saves. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1600dp-xxhdpi")
class BreaksCardTest : ScreenTest() {
    private var breaks by mutableStateOf<Breaks?>(null)

    private fun card(enabled: Boolean = true) = show {
        Column { MeadowCard { BreaksCard(breaks, enabled) { breaks = it } } }
    }

    private fun switch() = compose.onNode(isToggleable() and hasText(text(R.string.breaks_title)))
    private fun field(label: Int, value: String) = compose.onNodeWithContentDescription("${text(label)} $value")
    private fun type(vararg keys: String) = keys.forEach { compose.onNode(hasText(it)).performClick() }

    @Test
    fun `on gives a break after 30m for 1h, and off takes it away`() {
        card()
        switch().assertIsOff()
        field(R.string.breaks_after, "30m").assertDoesNotExist()
        switch().performClick()
        assertEquals(Breaks(30, 60), breaks)
        switch().assertIsOn()
        field(R.string.breaks_after, "30m").assertExists()
        field(R.string.breaks_rest, "1h").assertExists()
        assertAccessible()
        switch().performClick()
        assertNull(breaks)
    }

    @Test
    fun `each amount is typed on the keypad, and a break lasts 6m to 8h`() {
        breaks = Breaks(30, 60)
        card()
        field(R.string.breaks_after, "30m").performClick()
        type("4", "5")
        node(R.string.action_ok).performClick()
        assertEquals(Breaks(45, 60), breaks)

        field(R.string.breaks_rest, "1h").performClick()
        // 5 minutes away doesn't end a use, so it isn't a break.
        type("5")
        node(R.string.breaks_rest_min).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
        type("9", "00")
        node(R.string.breaks_rest_max).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
        node(R.string.action_cancel).performClick()
        assertEquals(Breaks(45, 60), breaks)

        field(R.string.breaks_after, "45m").performClick()
        type("5", "00")
        node(R.string.breaks_after_max).assertExists()
        node(R.string.action_ok).assertIsNotEnabled()
        assertAccessible()
    }

    @Test
    fun `while a change waits, the card can't be changed`() {
        breaks = Breaks(30, 60)
        card(enabled = false)
        switch().performClick()
        field(R.string.breaks_after, "30m").performClick()
        node(R.string.action_ok).assertDoesNotExist()
        assertEquals(Breaks(30, 60), breaks)
    }

    private fun editor(existing: AppLimit?, bumblebees: Int, saved: MutableList<AppLimit>) = show {
        Column {
            BackTopBar(text(R.string.limit_editor_existing), onBack = {})
            LimitEditor(
                "com.instagram.android",
                LimitEditorState(existing = existing, appName = "Instagram", loaded = true, bumblebeeCount = bumblebees, pendingKnown = true),
                onDone = {},
                save = { limit, _, _ -> saved += limit; ChangeOutcome.APPLIED },
            )
        }
    }

    @Test
    fun `the editor saves the breaks with the limit, and breaks alone are a limit`() {
        val saved = mutableListOf<AppLimit>()
        editor(existing = null, bumblebees = 0, saved = saved)
        compose.onNodeWithContentDescription("${text(R.string.limit_editor_daily)} 30m").performClick()
        node(R.string.keypad_no_limit).performClick()
        node(R.string.limit_editor_plant).performScrollTo().assertIsNotEnabled()
        switch().performScrollTo().performClick()
        node(R.string.limit_editor_plant).performScrollTo().performClick()
        compose.waitUntil(5_000) { saved.isNotEmpty() }
        assertEquals(Breaks(30, 60), saved.single().breaks)
        assertEquals(0, saved.single().dailyMinutes)
    }

    @Test
    fun `with Bumblebees, an earlier break saves at once, and a shorter one or none asks`() {
        val saved = mutableListOf<AppLimit>()
        editor(AppLimit("com.instagram.android", "Instagram", 30, 0, breaks = Breaks(30, 60)), bumblebees = 1, saved = saved)
        field(R.string.breaks_after, "30m").performScrollTo().performClick()
        type("2", "0")
        node(R.string.action_ok).performClick()
        node(R.string.limit_editor_loosens_title).assertDoesNotExist()
        field(R.string.breaks_rest, "1h").performScrollTo().performClick()
        type("3", "0")
        node(R.string.action_ok).performClick()
        node(R.string.limit_editor_loosens_title).performScrollTo().assertExists()
        // Back to an hour, then off: off asks too.
        field(R.string.breaks_rest, "30m").performScrollTo().performClick()
        type("1", "00")
        node(R.string.action_ok).performClick()
        node(R.string.limit_editor_loosens_title).assertDoesNotExist()
        switch().performScrollTo().performClick()
        node(R.string.limit_editor_loosens_title).performScrollTo().assertExists()
    }
}

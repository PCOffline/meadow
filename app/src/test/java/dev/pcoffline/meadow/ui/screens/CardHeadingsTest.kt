package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onFirst
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.settings.SettingsScreen
import dev.pcoffline.meadow.ui.stats.ProgressCard
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A screen reader can jump from card to card: each card's title is a heading. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CardHeadingsTest : ScreenTest() {
    private fun assertHeading(@StringRes id: Int) {
        compose.onAllNodes(hasText(text(id)) and isHeading()).onFirst().assertExists(text(id))
    }

    @Test
    fun `the cards of Settings`() {
        show { SettingsScreen(DemoGarden.robin, onBack = {}, onOpenSetup = {}, onOpenProfile = {}, onOpenLegal = {}) }
        listOf(
            R.string.settings_appearance_title, R.string.settings_help_title, R.string.settings_week_start,
            R.string.settings_limits_title, R.string.emergency_title, R.string.settings_protections_title,
            R.string.settings_privacy_title, R.string.settings_updates_title, R.string.settings_legal_title,
        ).forEach(::assertHeading)
    }

    @Test
    fun `the progress card`() {
        show { ProgressCard(DemoGarden.progress) }
        assertHeading(R.string.progress_title)
    }
}

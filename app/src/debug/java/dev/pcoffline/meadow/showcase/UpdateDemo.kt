package dev.pcoffline.meadow.showcase

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.update.UpdateDialog
import dev.pcoffline.meadow.ui.update.UpdatePhase
import dev.pcoffline.meadow.update.AvailableUpdate
import dev.pcoffline.meadow.update.ReleaseNotes
import dev.pcoffline.meadow.update.Version
import dev.pcoffline.meadow.update.VersionNotes

/** The update pop-up in each of its states, with real release notes and a picture from #223's story. */
internal object UpdateDemo {
    private fun update(version: String, body: String) =
        AvailableUpdate(Version.parse(version)!!, "", "", 0, null, "", ReleaseNotes.parse(body))

    val highlight = update(
        "0.7.0",
        """
        <!-- for people: start -->
        ### New
        - You can now give an app a break after some use in a row. (#223)
        - Set your hours, caps and limits on one week, and see exactly what a request changes. (#221)
        - Update notes say in plain words what is new and what is fixed. (#220)

        <!-- for people: end -->

        ## Highlights

        ### You can now give an app a break after some use in a row (#223)

        <img src="https://example.invalid/after/stories/BreaksStory/03.png" width="300" alt="Turn it on: a break after 30m, for 1h.">
        """.trimIndent(),
    )

    val fixes = update(
        "0.6.2",
        """
        <!-- for people: start -->
        ### Fixes
        - Chats open at the latest message, and the box clears as soon as you send. (#200)
        - An emoji at the end of a title stays on the line of its last word. (#190)
        - Each limit preset stays whole in large text. (#99)

        <!-- for people: end -->
        """.trimIndent(),
    )

    val stability = update(
        "0.7.1",
        "<!-- for people: start -->\nImproved stability and performance.\n\n<!-- for people: end -->",
    )

    /** A phone on 0.6.1, three versions behind. */
    val missed = stability.copy(missed = listOf(highlight, fixes).map { VersionNotes(it.version, it.notes, it.releaseNotes) })

    /** The pop-up over the page colour, as over the garden. [pictures] off: the picture can't load. */
    @Composable
    fun Popup(update: AvailableUpdate, phase: UpdatePhase = UpdatePhase.Ready, pictures: Boolean = true) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                UpdateDialog(
                    update, phase, onUpdate = {}, onRemindLater = {}, onDismiss = {}, onAllow = {}, onClose = {},
                    picture = { if (pictures) R.drawable.demo_update_highlight else null },
                )
            }
        }
    }
}

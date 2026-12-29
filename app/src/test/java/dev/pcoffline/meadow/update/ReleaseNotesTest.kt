package dev.pcoffline.meadow.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseNotesTest {
    private val picture = "https://raw.githubusercontent.com/o/r/refs/heads/pictures/pr-221/1/after/stories/WeekViewStory/02.png"

    private val body = """
        <!-- for people: start -->
        Your week is in one place now.

        ### New
        - Set your hours, caps and limits on one week, and see exactly what a request changes. (#221)
        - Update notes say in plain words what is new and what is fixed. (#220)

        ### Fixes
        - Chats open at the latest message. (#200)

        <!-- for people: end -->

        ## Highlights

        ### Set your hours, caps and limits on one week, and see exactly what a request changes (#221)

        <img src="$picture" width="300" alt="Press and hold Monday at 10:00, then drag to 18:00 on Friday.">

        ## All changes

        - feat(limits): set hours, caps and limits on one week view (#221)
        - feat(ci): make the release notes from a release note in each pull request (#220)
        - fix(chat): open at the latest message (#200)

        **Full comparison**: https://github.com/o/r/compare/v0.6.1...v0.7.0
    """.trimIndent()

    @Test
    fun `the notes have the overview, the highlights, and each list without the highlights' lines`() {
        assertEquals(
            ReleaseNotes(
                overview = "Your week is in one place now.",
                highlights = listOf(
                    Highlight(
                        "Set your hours, caps and limits on one week, and see exactly what a request changes",
                        picture,
                        "Press and hold Monday at 10:00, then drag to 18:00 on Friday.",
                    ),
                ),
                sections = listOf(
                    NoteSection("New", listOf("Update notes say in plain words what is new and what is fixed.")),
                    NoteSection("Fixes", listOf("Chats open at the latest message.")),
                ),
            ),
            ReleaseNotes.parse(body.replace("\n", "\r\n")),
        )
    }

    @Test
    fun `a list left empty by its highlight doesn't show, and a highlight can have no picture`() {
        val notes = ReleaseNotes.parse(
            """
            <!-- for people: start -->
            ### New
            - You can now give an app a break after some use in a row. (#223)

            <!-- for people: end -->

            ## Highlights

            ### You can now give an app a break after some use in a row (#223)

            ## All changes
            """.trimIndent(),
        )
        assertEquals(listOf(Highlight("You can now give an app a break after some use in a row", null, "")), notes?.highlights)
        assertEquals(emptyList<NoteSection>(), notes?.sections)
        assertNull(notes?.overview)
    }

    @Test
    fun `a release with no notable change has only its line`() {
        val notes = ReleaseNotes.parse("<!-- for people: start -->\nImproved stability and performance.\n\n<!-- for people: end -->\n\n## All changes\n- test: a (#1)")
        assertEquals(ReleaseNotes("Improved stability and performance.", emptyList(), emptyList()), notes)
    }

    @Test
    fun `a picture that isn't https doesn't count, and older notes have none of this`() {
        val notes = ReleaseNotes.parse(body.replace(picture, "http://example.com/a.png"))
        assertNull(notes?.highlights?.single()?.pictureUrl)
        assertNull(ReleaseNotes.parse("## What's Changed\n* feat: a by @sam in #1"))
        assertNull(ReleaseNotes.parse("<!-- for people: start -->\n- a"))
    }

    @Test
    fun `an update carries the notes of its release`() {
        val release = GitHubRelease(
            tag = "v0.7.0",
            body = body,
            assets = listOf(GitHubAsset("meadow-0.7.0.apk", "https://example.com/m.apk")),
        )
        assertEquals(ReleaseNotes.parse(body), Releases.updateFrom(listOf(release), "0.6.1")?.releaseNotes)
    }
}

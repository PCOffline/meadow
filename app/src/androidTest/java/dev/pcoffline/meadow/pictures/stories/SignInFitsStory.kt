package dev.pcoffline.meadow.pictures.stories

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.ui.auth.AuthScreen
import org.junit.Test

/** The name step of a new garden: its last button ends above the navigation bar. */
class SignInFitsStory : Story("The name step fits above the navigation bar") {
    private fun tap(id: Int) = compose.onNodeWithText(compose.activity.getString(id)).performClick()

    @Test
    fun story() {
        show(firstCaption = "Meadow as it opens for the first time.") { AuthScreen() }
        step("Next, twice, then Let's begin: who looks after this garden?") {
            repeat(2) {
                tap(R.string.intro_next)
                compose.waitForIdle()
                // The page slides in before its button changes.
                Thread.sleep(PAGE_MS)
            }
            tap(R.string.intro_begin)
        }
        step("Scroll to the end: the last button is above the navigation bar.") {
            repeat(3) { compose.onRoot().performTouchInput { swipeUp() } }
        }
    }

    private companion object {
        const val PAGE_MS = 800L
    }
}

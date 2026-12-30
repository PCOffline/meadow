package dev.pcoffline.meadow.ui.screens

import android.app.Application
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pcoffline.meadow.ui.MeadowRoot
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import dev.pcoffline.meadow.ui.theme.colorSchemeFor
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Each screen before the garden, on the page colour of the app's own day or night. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class RootColourTest : ScreenTest() {
    @Test
    fun `at night, the first screens are dark on a phone that is in light mode`() {
        compose.setContent { MeadowTheme(GardenTheme.MEADOW, DarkMode.DARK) { MeadowRoot(MutableStateFlow(null)) } }
        val shot = compose.onNode(isRoot()).captureToImage().toPixelMap()
        val page = colorSchemeFor(GardenTheme.MEADOW, dark = true).background
        val edge = shot[2, shot.height / 2]
        assertEquals(page.red, edge.red, 0.02f)
        assertEquals(page.green, edge.green, 0.02f)
        assertEquals(page.blue, edge.blue, 0.02f)
    }
}

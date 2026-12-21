package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pcoffline.meadow.ui.components.SkyPreview
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Test

/** The flowers on the hills behind the headers: five petals and a middle again, a little bigger (#217). */
class HillFlowersStory : Story("The flowers on the hills are simple again, and a little bigger") {
    private var theme by mutableStateOf(GardenTheme.MEADOW)

    @Composable
    private fun Hills() = Column {
        // By day and by night, large enough to see each petal.
        MeadowTheme(theme, DarkMode.LIGHT) { SkyPreview(Modifier.fillMaxWidth().height(240.dp)) }
        MeadowTheme(theme, DarkMode.DARK) { SkyPreview(Modifier.fillMaxWidth().height(240.dp)) }
    }

    @Test
    fun story() {
        show(firstCaption = "The meadow, by day and by night: five round petals round a middle, with no stem.") { Hills() }
        for ((each, caption) in listOf(
            GardenTheme.LAVENDER to "The lavender field: the petals take the theme's colours, in turn.",
            GardenTheme.SUNFLOWER to "The sunflower field: each flower keeps its place on the hills.",
            GardenTheme.MUSHROOM to "The mushroom forest keeps its toadstools, at their size.",
        )) {
            step(caption) { compose.runOnUiThread { theme = each } }
        }
    }
}

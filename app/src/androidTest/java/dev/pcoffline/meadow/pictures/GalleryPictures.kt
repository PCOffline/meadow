package dev.pcoffline.meadow.pictures

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pcoffline.meadow.data.Weather
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.showcase.Scenario
import dev.pcoffline.meadow.showcase.Scenarios
import dev.pcoffline.meadow.ui.SnackbarScope
import dev.pcoffline.meadow.ui.LocalAgesTo
import dev.pcoffline.meadow.ui.LocalNow
import dev.pcoffline.meadow.ui.components.LocalSkyHour
import dev.pcoffline.meadow.ui.components.LocalSkyWeather
import dev.pcoffline.meadow.ui.components.OfflineBar
import dev.pcoffline.meadow.ui.theme.DarkMode
import dev.pcoffline.meadow.ui.theme.GardenTheme
import dev.pcoffline.meadow.ui.theme.MeadowTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every state of every screen in the debug gallery ([Scenarios]), for the pull request pictures:
 * in the Meadow theme by day, in large text and on a narrow phone. The `looks` argument adds more
 * (.github/scripts/pictures_scope.py): `themes` each theme by day, `night` each theme by night,
 * `weather` each weather, and `all` every one of them (main). The Pictures workflow draws them for
 * the pull request and for its base, and shows the ones that changed. The sky, the weather and the motion are fixed, so two runs
 * of the same code draw the same pixels.
 *
 * Skipped unless run with `-Pandroid.testInstrumentationRunnerArguments.pictures=true`.
 */
@RunWith(AndroidJUnit4::class)
class GalleryPictures {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * One way to look at every screen: its folder [name], what it is in its [group] ([label]), and
     * the sky's [hour], 10:00 by day and 22:00 by night.
     */
    private data class Look(
        val name: String,
        val group: String,
        val label: String,
        val theme: GardenTheme = GardenTheme.MEADOW,
        val mode: DarkMode = DarkMode.LIGHT,
        val hour: Int = 10,
        val fontScale: Float = 1f,
        val narrow: Boolean = false,
    )

    private val everyLook by lazy {
        GardenTheme.entries.flatMap { theme ->
            val group = compose.activity.getString(theme.label)
            listOf(
                Look("${theme.key}-day", group, "Day", theme),
                Look("${theme.key}-night", group, "Night", theme, DarkMode.DARK, hour = 22),
            )
        } + listOf(
            Look("large-text", "Large text", "Day", fontScale = 1.5f),
            Look("narrow", "Narrow phone", "Day", narrow = true),
        )
    }

    /**
     * The looks to draw beyond [BASIC_LOOKS] under a clear sky: `themes`, `night`, `weather`, or
     * `all`. A pull request draws only those its change looks different in.
     */
    private val extra by lazy {
        InstrumentationRegistry.getArguments().getString("looks").orEmpty().split(",").toSet()
    }

    private fun drawn(look: Look, scenario: Scenario): Boolean {
        if ("all" in extra) return true
        val inLook = look.name in BASIC_LOOKS ||
            (look.mode == DarkMode.LIGHT && "themes" in extra) ||
            (look.mode == DarkMode.DARK && "night" in extra)
        return inLook && (!scenario.name.startsWith(WEATHER) || "weather" in extra)
    }

    @Before
    fun setUp() {
        Device.requirePictures()
        Device.prepare(animations = false)
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
    }

    @Test
    fun everyScreenInEveryLook() {
        var shown by mutableStateOf(everyLook.first() to 0)
        // Content can only be set once per test, so the look and the screen change through state.
        compose.setContent {
            val (look, index) = shown
            MeadowTheme(look.theme, look.mode) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalSkyHour provides look.hour,
                    LocalSkyWeather provides Weather.CLEAR,
                    LocalDensity provides Density(density.density, density.fontScale * look.fontScale),
                    LocalNow provides { Device.now },
                    LocalAgesTo provides { DemoGarden.now },
                ) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        // A narrow phone's width, in the middle of this one.
                        val frame = if (look.narrow) Modifier.width(NARROW).fillMaxHeight().align(Alignment.Center) else Modifier.fillMaxSize()
                        // As the gallery shows a state: below the status bar, the offline strip on top. An
                        // emulator can start with a status bar that is shorter than the camera's cutout.
                        // Below both, each screen starts at the same height on every run.
                        val top = WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)
                        Column(frame.windowInsetsPadding(top)) {
                            OfflineBar()
                            Box(Modifier.weight(1f)) {
                                // A fresh start for each state, so nothing carries over from the last one.
                                key(look, index) { SnackbarScope { Scenarios.all[index].content() } }
                            }
                        }
                    }
                }
            }
        }
        // The window fades in as the test starts: the first picture waits until it has.
        compose.waitForIdle()
        Device.waitForWindow(compose.activity)
        Thread.sleep(WINDOW_MS)
        Device.writeSystemBars("gallery", compose.activity)
        // Each screen in each look in turn, and an index with their names, in this order. What
        // isn't drawn is listed too, so the workflow doesn't count it as gone.
        val index = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        var screen = ""
        Scenarios.all.forEachIndexed { i, scenario ->
            // Again for each screen: Android's status bar can go back to the real time partway through.
            if (scenario.screen != screen) Device.tidyStatusBar()
            screen = scenario.screen
            everyLook.forEach { look ->
                val path = "${look.name}/${slug(scenario.screen)}--${slug(scenario.name)}.png"
                if (!drawn(look, scenario)) {
                    skipped += path
                    return@forEach
                }
                if ("gallery/$path" in Device.drawn) {
                    // An earlier emulator drew it before it stopped.
                    index += listOf(path, scenario.screen, scenario.name, look.label, look.group).joinToString("\t")
                    return@forEach
                }
                shown = look to i
                compose.waitForIdle()
                Thread.sleep(SETTLE_MS)
                Device.waitForImages()
                // An image that loaded late changes the screen once more.
                compose.waitForIdle()
                Device.waitForFrames()
                Device.screenshot("gallery/$path")
                index += listOf(path, scenario.screen, scenario.name, look.label, look.group).joinToString("\t")
            }
        }
        Device.write("gallery/index.tsv", index.joinToString("\n"))
        Device.write("gallery/skipped.tsv", skipped.joinToString("\n"))
    }

    private companion object {
        val NARROW = 320.dp

        /** The looks that every pull request draws: one theme by day, large text and a narrow phone. */
        val BASIC_LOOKS = setOf("meadow-day", "large-text", "narrow")

        /** The start of each weather's state, over the lived-in garden. */
        const val WEATHER = "Weather:"

        /** Long enough for images to start to load; the motion is off, so nothing else moves. */
        const val SETTLE_MS = 300L

        /** Longer than a window takes to fade in. */
        const val WINDOW_MS = 2_000L

        fun slug(text: String) = text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }
}

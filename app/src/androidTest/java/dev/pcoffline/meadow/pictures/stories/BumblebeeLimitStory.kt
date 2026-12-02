package dev.pcoffline.meadow.pictures.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.Schedule
import dev.pcoffline.meadow.data.SharedPage
import dev.pcoffline.meadow.data.TimeCap
import dev.pcoffline.meadow.data.TimeWindow
import dev.pcoffline.meadow.showcase.DemoGarden
import dev.pcoffline.meadow.ui.circle.FriendPage
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.limits.LimitMenuActions
import org.junit.Test

/** A tap on a limit in a Bumblebee's page shows it in a sheet: its week, its rows and what to do with it. */
class BumblebeeLimitStory : Story("See a Bumblebee's limit with its week") {
    private fun opens(name: String) = SemanticsMatcher("opens $name's limit") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == compose.activity.getString(R.string.limit_menu_open, name)
    }

    @Test
    fun story() {
        val youtube = AppLimit(
            "demo.youtube", "YouTube", 60, 300,
            schedule = Schedule((1..5).associateWith { listOf(TimeWindow(480, 600), TimeWindow(1080, 1320)) }),
            caps = listOf(TimeCap(listOf(6, 7), 840, 1080, 30)),
        )
        val reader = AppLimit("demo.reader", "Reader", 45, 0)
        val maya = DemoGarden.maya
        show(firstCaption = "Maya's page lists her limits.") {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                BackTopBar(maya.displayName, onBack = {})
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                    FriendPage(
                        SharedPage(maya, null, null, null, listOf(youtube, reader)),
                        limitMenu = LimitMenuActions(onCopy = {}, onSuggest = { _, _, _ -> }),
                    )
                }
            }
        }
        step("A tap on YouTube shows its week, its rows, Suggest a change and Copy this limit.") {
            compose.onNode(opens("YouTube")).performClick()
        }
        step("A limit with no hours or caps shows each day allowed, and its daily limit.") {
            Espresso.pressBack()
            compose.waitForIdle()
            compose.onNode(opens("Reader")).performClick()
        }
    }
}
